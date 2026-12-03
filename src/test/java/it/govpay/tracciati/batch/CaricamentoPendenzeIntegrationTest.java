/*
 * GovPay - Porta di Accesso al Nodo dei Pagamenti SPC
 * http://www.gov4j.it/govpay
 *
 * Copyright (c) 2014-2026 Link.it srl (http://www.link.it).
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License version 3, as published by
 * the Free Software Foundation.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 *
 */
package it.govpay.tracciati.batch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import com.sun.net.httpserver.HttpServer;

import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.FormatoTracciato;
import it.govpay.tracciati.batch.entity.Operatore;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoElaborazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.TipoTracciato;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.entity.Utenza;
import it.govpay.tracciati.batch.entity.Versamento;
import it.govpay.tracciati.batch.repository.OperatoreRepository;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.repository.TracciatoRepository;
import it.govpay.tracciati.batch.repository.VersamentoRepository;
import jakarta.persistence.EntityManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Caricamento di un tracciato JSON dal job fino alle chiamate HTTP verso un finto
 * {@code govpay-pendenze-api}, con il database su H2.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
		"spring.jpa.hibernate.ddl-auto=create-drop",
		"spring.datasource.url=jdbc:h2:mem:caricamento;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
		"govpay.tracciati.pendenze-api.username=batch",
		"govpay.tracciati.pendenze-api.password=segreta",
		"govpay.batch.caricamento-chunk-size=1"})
class CaricamentoPendenzeIntegrationTest {

	private static final String DOMINIO = "12345678901";

	record Chiamata(String metodo, String path, String autorizzazione, String operatore, String tipoContenuto,
			String corpo) {
	}

	record Risposta(int stato, String corpo) {
	}

	private static final List<Chiamata> CHIAMATE = new CopyOnWriteArrayList<>();
	private static volatile Function<Chiamata, Risposta> comportamento;
	private static final HttpServer SERVER = avvia();

	@Autowired
	private JobOperator jobOperator;
	@Autowired
	@Qualifier(Costanti.ELABORAZIONE_TRACCIATI_PENDENZE_JOB_NAME)
	private Job job;
	@Autowired
	private TracciatoRepository tracciatoRepository;
	@Autowired
	private OperazioneRepository operazioneRepository;
	@Autowired
	private VersamentoRepository versamentoRepository;
	@Autowired
	private OperatoreRepository operatoreRepository;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private TransactionTemplate transazione;
	@Autowired
	private ObjectMapper objectMapper;

	private static HttpServer avvia() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", exchange -> {
				Chiamata chiamata = new Chiamata(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
						exchange.getRequestHeaders().getFirst("Authorization"),
						exchange.getRequestHeaders().getFirst("GOVPAY-ON-BEHALF-OF"),
						exchange.getRequestHeaders().getFirst("Content-Type"),
						new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				CHIAMATE.add(chiamata);
				Risposta risposta = comportamento.apply(chiamata);
				byte[] corpo = risposta.corpo().getBytes(StandardCharsets.UTF_8);
				exchange.getResponseHeaders().add("Content-Type", "application/json");
				exchange.sendResponseHeaders(risposta.stato(), corpo.length == 0 ? -1 : corpo.length);
				exchange.getResponseBody().write(corpo);
				exchange.close();
			});
			// una risposta lenta non deve trattenere le chiamate successive
			server.setExecutor(Executors.newCachedThreadPool(r -> {
				Thread t = new Thread(r);
				t.setDaemon(true);
				return t;
			}));
			server.start();
			return server;
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@DynamicPropertySource
	static void url(DynamicPropertyRegistry registry) {
		registry.add("govpay.tracciati.pendenze-api.read-timeout-ms", () -> "500");
		registry.add("govpay.tracciati.pendenze-api.base-url",
				() -> "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/v2");
	}

	@AfterAll
	static void ferma() {
		SERVER.stop(0);
	}

	@BeforeEach
	void prepara() {
		CHIAMATE.clear();
		comportamento = c -> c.metodo().equals("PUT")
				? new Risposta(201, "{\"idDominio\":\"" + DOMINIO + "\",\"numeroAvviso\":\"301000000000000001\"}")
				: new Risposta(200, "");
		// con ddl-auto Hibernate crea colonne corte, che nello schema GovPay sono TEXT/CLOB e BYTEA
		this.jdbc.execute("ALTER TABLE tracciati ALTER COLUMN bean_dati SET DATA TYPE CLOB");
		this.jdbc.execute("ALTER TABLE tracciati ALTER COLUMN raw_richiesta SET DATA TYPE VARBINARY(100000)");
		this.jdbc.execute("ALTER TABLE tracciati ALTER COLUMN raw_esito SET DATA TYPE VARBINARY(100000)");
		this.jdbc.execute("ALTER TABLE operazioni ALTER COLUMN dati_richiesta SET DATA TYPE VARBINARY(100000)");
		this.jdbc.execute("ALTER TABLE operazioni ALTER COLUMN dati_risposta SET DATA TYPE VARBINARY(100000)");
		this.jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
		this.operazioneRepository.deleteAll();
		this.tracciatoRepository.deleteAll();
		this.versamentoRepository.deleteAll();
		this.jdbc.execute("DELETE FROM applicazioni");
		this.jdbc.execute("DELETE FROM domini");
		this.jdbc.update("INSERT INTO applicazioni (id, cod_applicazione, auto_iuv, firma_ricevuta, trusted, id_utenza) "
				+ "VALUES (7, 'APP', false, '0', false, 1)");
		this.jdbc.update("INSERT INTO domini (id, cod_dominio, ragione_sociale, aux_digit, iuv_prefix, intermediato, "
				+ "pagamento_sito, scarica_fr, abilitato, id_stazione) "
				+ "VALUES (3, ?, 'Ente', 0, '', true, false, false, true, 1)", DOMINIO);
		this.transazione.executeWithoutResult(s -> {
			this.entityManager.merge(new Utenza(1L, "mario.rossi"));
			this.entityManager.merge(new Operatore(5L, 1L));
		});
	}

	@Test
	void inserimentiPoiAnnullamentiConGliEsitiDiOgniRiga() throws Exception {
		pendenzaEsistente("DA-ANNULLARE", 3L, "NON_ESEGUITO");
		pendenzaEsistente("GIA-ANNULLATA", 3L, "ANNULLATO");
		pendenzaEsistente("ALTRO-ENTE", 99L, "NON_ESEGUITO");
		comportamento = c -> {
			if (c.path().endsWith("/RIFIUTATA")) {
				return new Risposta(403, "{\"status\":403,\"title\":\"Forbidden\",\"detail\":\"dominio non autorizzato\"}");
			}
			return c.metodo().equals("PUT")
					? new Risposta(201, "{\"idDominio\":\"" + DOMINIO + "\",\"numeroAvviso\":\"301000000000000001\"}")
					: new Risposta(200, "");
		};
		Tracciato tracciato = tracciato("{\"idTracciato\":\"T\",\"idDominio\":\"" + DOMINIO + "\",\"inserimenti\":["
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"NUOVA\",\"importo\":10.50,\"nome\":\"n\","
				+ "\"dataCaricamento\":\"2026-01-01\",\"dataScadenza\":\"2026-12-31\"},"
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"RIFIUTATA\",\"importo\":1},"
				+ "{\"idA2A\":\"APP\"}],\"annullamenti\":["
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"DA-ANNULLARE\",\"motivoAnnullamento\":\"errata\"},"
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"GIA-ANNULLATA\",\"motivoAnnullamento\":\"x\"},"
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"ALTRO-ENTE\",\"motivoAnnullamento\":\"x\"}]}");

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals(3, CHIAMATE.size());
		assertEquals(List.of("PUT", "PUT", "PATCH"), CHIAMATE.stream().map(Chiamata::metodo).toList());
		Chiamata put = chiamata("/v2/pendenze/APP/NUOVA");
		assertEquals("Basic " + Base64.getEncoder().encodeToString("batch:segreta".getBytes()), put.autorizzazione());
		assertEquals("mario.rossi", put.operatore());
		assertEquals(this.objectMapper.readTree("{\"importo\":10.50,\"dataScadenza\":\"2026-12-31\",\"idDominio\":\""
				+ DOMINIO + "\"}"), this.objectMapper.readTree(put.corpo()));
		assertTrue(put.corpo().contains("10.5"));
		assertEquals("application/json", put.tipoContenuto());
		Chiamata patch = chiamata("/v2/pendenze/APP/DA-ANNULLARE");
		assertEquals("application/json-patch+json", patch.tipoContenuto());
		assertEquals(this.objectMapper.readTree("[{\"op\":\"REPLACE\",\"path\":\"/stato\",\"value\":\"ANNULLATA\"},"
				+ "{\"op\":\"REPLACE\",\"path\":\"/descrizioneStato\",\"value\":\"errata\"}]"),
				this.objectMapper.readTree(patch.corpo()));

		List<Operazione> operazioni = operazioni(tracciato);
		assertEquals(List.of(StatoOperazione.ESEGUITO_OK, StatoOperazione.ESEGUITO_KO, StatoOperazione.ESEGUITO_KO,
				StatoOperazione.ESEGUITO_OK, StatoOperazione.ESEGUITO_OK, StatoOperazione.ESEGUITO_KO),
				operazioni.stream().map(Operazione::getStato).toList());
		assertEquals(7L, operazioni.get(0).getIdApplicazione());
		assertEquals("dominio non autorizzato", operazioni.get(1).getDettaglioEsito());
		assertTrue(operazioni.get(5).getDettaglioEsito().contains("non appartiene al dominio"));

		// le pendenze annullate non sono avvisi da stampare
		assertTrue(this.versamentoRepository.findVersamentiDaStampare(tracciato.getId(), PageRequest.of(0, 10)).isEmpty());

		TracciatoPendenza beanDati = beanDati(tracciato);
		assertEquals(3, beanDati.getNumAddTotali());
		assertEquals(1, beanDati.getNumAddOk());
		assertEquals(2, beanDati.getNumAddKo());
		assertEquals(2, beanDati.getNumDelOk());
		assertEquals(1, beanDati.getNumDelKo());
		assertEquals(StatoElaborazione.COMPLETATO, ricarica(tracciato).getStato());
	}

	@Test
	void ogniFallimentoEEsitoDellaRigaSenzaNuoviTentativi() throws Exception {
		comportamento = c -> {
			if (c.path().endsWith("/P1")) {
				return new Risposta(503, "{\"status\":503,\"detail\":\"servizio fermo\"}");
			}
			if (c.path().endsWith("/P2")) {
				return new Risposta(401, "");
			}
			if (c.path().endsWith("/P3")) {
				attendi(1500);
			}
			return new Risposta(201, "{\"numeroAvviso\":\"1\"}");
		};
		Tracciato tracciato = tracciato("{\"idTracciato\":\"T\",\"inserimenti\":["
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"P1\",\"documento\":{\"identificativo\":\"D\"}},"
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"P2\",\"documento\":{\"identificativo\":\"D\"}},"
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"P3\",\"documento\":{\"identificativo\":\"D\"}},"
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"P4\",\"documento\":{\"identificativo\":\"D\"}}]}");

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals(List.of("/v2/pendenze/APP/P1", "/v2/pendenze/APP/P2", "/v2/pendenze/APP/P3",
				"/v2/pendenze/APP/P4"), CHIAMATE.stream().map(Chiamata::path).toList());
		List<Operazione> operazioni = operazioni(tracciato);
		assertEquals(List.of(StatoOperazione.ESEGUITO_KO, StatoOperazione.ESEGUITO_KO, StatoOperazione.ESEGUITO_KO,
				StatoOperazione.ESEGUITO_OK), operazioni.stream().map(Operazione::getStato).toList());
		assertEquals("Esito incerto, l'operazione potrebbe essere stata eseguita: "
				+ "govpay-pendenze-api ha risposto HTTP 503: servizio fermo", operazioni.get(0).getDettaglioEsito());
		assertEquals("govpay-pendenze-api ha risposto HTTP 401", operazioni.get(1).getDettaglioEsito());
		assertTrue(operazioni.get(2).getDettaglioEsito().startsWith("Esito incerto"));
		Tracciato completato = ricarica(tracciato);
		assertEquals(StatoElaborazione.COMPLETATO, completato.getStato());
		assertNotNull(completato.getRawEsito());
		assertEquals(1, beanDati(tracciato).getNumAddOk());
		assertEquals(3, beanDati(tracciato).getNumAddKo());
	}

	@Test
	void rigaInterrottaNonEEseguitaDiNuovo() throws Exception {
		Tracciato tracciato = tracciato("{\"idTracciato\":\"T\",\"inserimenti\":["
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"P1\"},{\"idA2A\":\"APP\",\"idPendenza\":\"P2\"}]}");
		this.operazioneRepository.save(Operazione.builder()
				.idTracciato(tracciato.getId())
				.lineaElaborazione(1L)
				.tipoOperazione(TipoOperazione.ADD)
				.stato(StatoOperazione.ESEGUITO_KO)
				.dettaglioEsito("Esito non noto, l'operazione potrebbe essere stata eseguita: elaborazione interrotta")
				.build());

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals(List.of("/v2/pendenze/APP/P2"), CHIAMATE.stream().map(Chiamata::path).toList());
		assertEquals(StatoElaborazione.COMPLETATO, ricarica(tracciato).getStato());
		assertEquals(1, beanDati(tracciato).getNumAddOk());
		assertEquals(1, beanDati(tracciato).getNumAddKo());
	}

	private static void attendi(long millisecondi) {
		try {
			Thread.sleep(millisecondi);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private JobExecution esegui() throws Exception {
		return this.jobOperator.start(this.job,
				new JobParametersBuilder().addLong("run", System.nanoTime()).toJobParameters());
	}

	private Tracciato tracciato(String json) {
		return this.tracciatoRepository.save(Tracciato.builder()
				.codDominio(DOMINIO)
				.formato(FormatoTracciato.JSON)
				.tipo(TipoTracciato.PENDENZA)
				.stato(StatoElaborazione.ELABORAZIONE)
				.dataCaricamento(LocalDateTime.now())
				.fileNameRichiesta("tracciato.json")
				.rawRichiesta(json.getBytes(StandardCharsets.UTF_8))
				.beanDati("{\"stepElaborazione\":\"NUOVO\",\"stampaAvvisi\":false}")
				.idOperatore(5L)
				.build());
	}

	private void pendenzaEsistente(String idPendenza, Long idDominio, String stato) {
		this.versamentoRepository.save(Versamento.builder()
				.codVersamentoEnte(idPendenza)
				.numeroAvviso("3" + idDominio)
				.statoVersamento(stato)
				.dataCreazione(LocalDateTime.now())
				.dataOraUltimoAggiornamento(LocalDateTime.now())
				.debitoreIdentificativo("X")
				.debitoreAnagrafica("X")
				.srcDebitoreIdentificativo("X")
				.tipo("DOVUTO")
				.statoPagamento("NON_PAGATO")
				.idDominio(idDominio)
				.idApplicazione(7L)
				.idTipoVersamento(1L)
				.idTipoVersamentoDominio(1L)
				.build());
	}

	private Chiamata chiamata(String path) {
		return CHIAMATE.stream().filter(c -> c.path().equals(path)).findFirst().orElseThrow();
	}

	private Tracciato ricarica(Tracciato tracciato) {
		return this.tracciatoRepository.findById(tracciato.getId()).orElseThrow();
	}

	private TracciatoPendenza beanDati(Tracciato tracciato) {
		return this.objectMapper.readValue(ricarica(tracciato).getBeanDati(), TracciatoPendenza.class);
	}

	private List<Operazione> operazioni(Tracciato tracciato) {
		return new ArrayList<>(this.operazioneRepository.findAll().stream()
				.filter(o -> o.getIdTracciato().equals(tracciato.getId()))
				.sorted(java.util.Comparator.comparing(Operazione::getLineaElaborazione))
				.toList());
	}
}
