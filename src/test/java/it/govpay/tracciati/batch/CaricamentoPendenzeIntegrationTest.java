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
import tools.jackson.databind.JsonNode;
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
		// tabelle e colonna del modello delle posizioni debitorie non mappate dalle entity del batch
		this.jdbc.execute("ALTER TABLE versamenti ADD COLUMN IF NOT EXISTS id_opzione_pagamento BIGINT");
		this.jdbc.execute("CREATE TABLE IF NOT EXISTS pd_debitori "
				+ "(id BIGINT PRIMARY KEY, id_documento BIGINT, id_debitore BIGINT)");
		this.jdbc.execute("CREATE TABLE IF NOT EXISTS debitori (id BIGINT PRIMARY KEY, tipo VARCHAR(1), "
				+ "identificativo VARCHAR(35), anagrafica VARCHAR(70), indirizzo VARCHAR(70), civico VARCHAR(16), "
				+ "cap VARCHAR(16), localita VARCHAR(35), provincia VARCHAR(35), nazione VARCHAR(2), "
				+ "email VARCHAR(256), cellulare VARCHAR(35))");
		this.jdbc.execute("DELETE FROM debitori");
		this.jdbc.execute("DELETE FROM tipi_versamento");
		for (String colonna : List.of("trac_csv_header_risposta", "trac_csv_template_richiesta",
				"trac_csv_template_risposta")) {
			this.jdbc.execute("ALTER TABLE tipi_versamento ALTER COLUMN " + colonna + " SET DATA TYPE CLOB");
			this.jdbc.execute("ALTER TABLE tipi_vers_domini ALTER COLUMN " + colonna + " SET DATA TYPE CLOB");
		}
		this.jdbc.execute("DELETE FROM tipi_vers_domini");
		this.jdbc.execute("ALTER TABLE configurazione ALTER COLUMN valore SET DATA TYPE CLOB");
		this.jdbc.execute("DELETE FROM configurazione");
		this.jdbc.execute("CREATE TABLE IF NOT EXISTS opzioni_pagamento (id BIGINT PRIMARY KEY, id_pd_debitore BIGINT)");
		this.jdbc.execute("DELETE FROM opzioni_pagamento");
		this.jdbc.execute("DELETE FROM pd_debitori");
		this.jdbc.execute("DELETE FROM documenti");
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
					? new Risposta(201, "{\"idDominio\":\"" + DOMINIO + "\",\"numeroAvviso\":\"301000000000000001\","
							+ "\"stato\":\"NON_ESEGUITA\",\"importo\":12345678.90,\"dataScadenza\":\"2026-12-31\","
							+ "\"descrizione\":\"causale\",\"qrcode\":\"QR\",\"barcode\":\"BAR\",\"pdf\":\"UERG\"}")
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

		assertEquals(4, CHIAMATE.size());
		assertEquals(List.of("PUT", "PUT", "PATCH", "PATCH"), CHIAMATE.stream().map(Chiamata::metodo).toList());
		Chiamata put = chiamata("/v2/pendenze/APP/NUOVA");
		assertEquals("Basic " + Base64.getEncoder().encodeToString("batch:segreta".getBytes()), put.autorizzazione());
		assertEquals("mario.rossi", put.operatore());
		assertEquals(this.objectMapper.readTree("{\"importo\":10.50,\"dataScadenza\":\"2026-12-31\",\"idDominio\":\""
				+ DOMINIO + "\",\"soggettoPagatore\":{\"tipo\":\"F\",\"identificativo\":\"ANONIMO\","
				+ "\"anagrafica\":\"ANONIMO\"}}"), this.objectMapper.readTree(put.corpo()));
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

		String file = new String(ricarica(tracciato).getRawEsito(), StandardCharsets.UTF_8);
		assertTrue(file.contains("\"importo\":12345678.90"), file);
		JsonNode esito = this.objectMapper.readTree(file);
		assertEquals(this.objectMapper.readTree("{\"idA2A\":\"APP\",\"idPendenza\":\"NUOVA\",\"tipoOperazione\":\"ADD\","
				+ "\"stato\":\"ESEGUITO\",\"esito\":\"ADD_OK\",\"numero\":1,\"dati\":{\"stato\":\"Non pagato\","
				+ "\"importo\":12345678.90,\"idDominio\":\"" + DOMINIO + "\",\"numeroAvviso\":\"301000000000000001\","
				+ "\"dataScadenza\":\"2026-12-31\",\"descrizione\":\"causale\",\"qrcode\":\"QR\",\"barcode\":\"BAR\"}}"),
				esito.path("inserimenti").get(0));
		assertEquals(this.objectMapper.readTree("{\"idA2A\":\"APP\",\"idPendenza\":\"RIFIUTATA\","
				+ "\"tipoOperazione\":\"ADD\",\"stato\":\"SCARTATO\",\"esito\":\"ADD_KO\","
				+ "\"descrizioneEsito\":\"dominio non autorizzato\",\"numero\":2,\"dati\":{\"categoria\":\"AUTORIZZAZIONE\","
				+ "\"codice\":\"403000\",\"descrizione\":\"Operazione non autorizzata\","
				+ "\"dettaglio\":\"dominio non autorizzato\"}}"), esito.path("inserimenti").get(1));
		assertEquals("400000", esito.path("inserimenti").get(2).path("dati").path("codice").asString());
		assertEquals(this.objectMapper.readTree("{\"idA2A\":\"APP\",\"idPendenza\":\"DA-ANNULLARE\","
				+ "\"tipoOperazione\":\"DEL\",\"stato\":\"ESEGUITO\",\"esito\":\"DEL_OK\",\"descrizioneEsito\":"
				+ "\"Versamento [CodApplicazione:APP Id:DA-ANNULLARE] eliminato con successo\",\"numero\":4}"),
				esito.path("annullamenti").get(0));
		assertEquals("DEL_OK", esito.path("annullamenti").get(1).path("esito").asString());
		assertEquals("DEL_KO", esito.path("annullamenti").get(2).path("esito").asString());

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
	void annullamentoDiPendenzaGiaAnnullataConLEsitoDiPendenzeApi() throws Exception {
		pendenzaEsistente("GIA-ANNULLATA", 3L, "ANNULLATO");
		comportamento = c -> new Risposta(403, "{\"status\":403,\"detail\":\"applicazione non autorizzata\"}");
		Tracciato tracciato = tracciato("{\"idTracciato\":\"T\",\"annullamenti\":["
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"GIA-ANNULLATA\",\"motivoAnnullamento\":\"x\"}]}");

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals(List.of("PATCH"), CHIAMATE.stream().map(Chiamata::metodo).toList());
		assertEquals(List.of(StatoOperazione.ESEGUITO_KO),
				operazioni(tracciato).stream().map(Operazione::getStato).toList());
		assertEquals("applicazione non autorizzata", operazioni(tracciato).get(0).getDettaglioEsito());
	}

	@Test
	void documentiDellePosizioniGiaPresenti() {
		pendenzaEsistente("P1", 3L, "NON_ESEGUITO");
		pendenzaEsistente("P2", 3L, "NON_ESEGUITO");
		pendenzaEsistente("SENZA", 3L, "NON_ESEGUITO");
		this.jdbc.update("INSERT INTO documenti (id, cod_documento, descrizione, id_applicazione, id_dominio) "
				+ "VALUES (1, 'DOC', 'd', 7, 3)");
		this.jdbc.update("INSERT INTO pd_debitori (id, id_documento) VALUES (1, 1)");
		this.jdbc.update("INSERT INTO opzioni_pagamento (id, id_pd_debitore) VALUES (1, 1)");
		this.jdbc.update("UPDATE versamenti SET id_opzione_pagamento = 1 WHERE cod_versamento_ente IN ('P1', 'P2')");

		List<String> trovati = this.versamentoRepository.findDocumenti(7L, List.of("P1", "P2", "SENZA", "ASSENTE"))
				.stream().map(r -> r[0] + "=" + r[1]).sorted().toList();

		assertEquals(List.of("P1=DOC", "P2=DOC"), trovati);
	}

	@Test
	void csvConITemplateStandardDellaConfigurazione() throws Exception {
		configuraTracciatoCsv();
		debitoreEDocumento("NUOVA", "DOC1");
		pendenzaEsistente("DA-ANNULLARE", 3L, "NON_ESEGUITO");
		debitoreEDocumento("DA-ANNULLARE", "0123456789abcdef0123456789abcdef");
		comportamento = c -> {
			if (c.path().endsWith("/RIFIUTATA")) {
				return new Risposta(403, "{\"status\":403,\"detail\":\"dominio non autorizzato\"}");
			}
			return c.metodo().equals("PUT")
					? new Risposta(201, "{\"numeroAvviso\":\"301000000000000001\",\"numeroDocumento\":\"DOC1\"}")
					: new Risposta(200, "");
		};
		Tracciato tracciato = tracciatoCsv("intestazione\n" + rigaStandard("NUOVA", "10.50") + "\n"
				+ rigaStandard("RIFIUTATA", "1.00") + "\n" + rigaStandard("DA-ANNULLARE", "0") + "\n");

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals(List.of("PUT /v2/pendenze/APP/NUOVA", "PUT /v2/pendenze/APP/RIFIUTATA",
				"PATCH /v2/pendenze/APP/DA-ANNULLARE"),
				CHIAMATE.stream().map(c -> c.metodo() + " " + c.path()).sorted(java.util.Comparator
						.comparing((String s) -> s.contains("DA-ANNULLARE")).thenComparing(s -> s)).toList());
		JsonNode corpo = this.objectMapper.readTree(chiamata("/v2/pendenze/APP/NUOVA").corpo());
		assertEquals(DOMINIO, corpo.path("idDominio").asString());
		assertEquals("10.50", corpo.path("importo").asString());
		assertEquals("RSSMRA80A01H501U", corpo.path("soggettoPagatore").path("identificativo").asString());
		assertEquals("IT60X0542811101000000123456", corpo.path("voci").get(0).path("ibanAccredito").asString());
		assertEquals(List.of(TipoOperazione.ADD, TipoOperazione.ADD, TipoOperazione.DEL),
				operazioni(tracciato).stream().map(Operazione::getTipoOperazione).toList());

		String[] esito = new String(ricarica(tracciato).getRawEsito(), StandardCharsets.UTF_8).split("\r?\n");
		List<String> righe = java.util.Arrays.stream(esito).filter(r -> !r.isBlank()).toList();
		assertEquals("intestazione risposta", righe.get(0));
		assertEquals("APP,NUOVA," + DOMINIO + ",DIRITTI,301000000000000001," + DOMINIO + "_DOC_DOC1.pdf,F,"
				+ "RSSMRA80A01H501U,Mario Rossi,Via Roma,1,00100,Roma,RM,IT,m@example.org,333,", righe.get(1));
		assertEquals("\"\",,,,,,,,,,,,,,,,,dominio non autorizzato", righe.get(2));
		// una pendenza senza documento non ha il documento nel nome del PDF
		assertEquals("APP,DA-ANNULLARE," + DOMINIO + ",DIRITTI,3" + 3 + "," + DOMINIO + "_33.pdf,F,"
				+ "RSSMRA80A01H501U,Mario Rossi,Via Roma,1,00100,Roma,RM,IT,m@example.org,333,"
				+ "Versamento [CodApplicazione:APP Id:DA-ANNULLARE] eliminato con successo", righe.get(3));
		TracciatoPendenza beanDati = beanDati(tracciato);
		assertEquals(3, beanDati.getNumAddTotali());
		assertEquals(1, beanDati.getNumAddOk());
		assertEquals(1, beanDati.getNumAddKo());
		assertEquals(1, beanDati.getNumDelOk());
		assertEquals(StatoElaborazione.COMPLETATO, ricarica(tracciato).getStato());
	}

	@Test
	void csvConITemplateDelTipoPendenza() throws Exception {
		this.jdbc.update("INSERT INTO tipi_versamento (id, cod_tipo_versamento, descrizione, abilitato, "
				+ "trac_csv_tipo, trac_csv_header_risposta, trac_csv_template_richiesta, trac_csv_template_risposta) "
				+ "VALUES (1, 'DIRITTI', 'd', true, 'freemarker', 'del tipo', ?, ?)",
				base64("{\"idA2A\":\"APP\",\"idPendenza\":\"${lineaCsvRichiesta}\",\"causale\":\"${idTipoVersamento}\"}"),
				base64("${esitoOperazione};${descrizioneEsitoOperazione!}\n"));
		this.jdbc.update("INSERT INTO tipi_vers_domini (id, id_tipo_versamento, id_dominio, trac_csv_header_risposta) "
				+ "VALUES (1, 1, 3, 'del dominio')");
		Tracciato tracciato = tracciatoCsv("intestazione\nP1\n");
		tracciato.setCodTipoVersamento("DIRITTI");
		this.tracciatoRepository.save(tracciato);

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals("DIRITTI", this.objectMapper.readTree(chiamata("/v2/pendenze/APP/P1").corpo())
				.path("causale").asString());
		assertEquals("del dominio\nESEGUITO_OK;\n",
				new String(ricarica(tracciato).getRawEsito(), StandardCharsets.UTF_8));
	}

	private void configuraTracciatoCsv() throws IOException {
		var valore = this.objectMapper.createObjectNode()
				.put("tipo", "freemarker")
				.put("intestazione", "intestazione risposta")
				.put("richiesta", base64(risorsa("csv/csv-standard-request.ftl")))
				.put("risposta", base64(risorsa("csv/csv-standard-response.ftl")));
		this.jdbc.update("INSERT INTO configurazione (id, nome, valore) VALUES (1, 'tracciato_csv', ?)",
				this.objectMapper.writeValueAsString(valore));
		this.jdbc.update("INSERT INTO tipi_versamento (id, cod_tipo_versamento, descrizione, abilitato) "
				+ "VALUES (1, 'DIRITTI', 'd', true)");
	}

	private static String risorsa(String nome) throws IOException {
		try (var in = CaricamentoPendenzeIntegrationTest.class.getClassLoader().getResourceAsStream(nome)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private static String base64(String testo) {
		return Base64.getEncoder().encodeToString(testo.getBytes(StandardCharsets.UTF_8));
	}

	private static String rigaStandard(String idPendenza, String importo) {
		String[] colonne = new String[87];
		java.util.Arrays.fill(colonne, "");
		String[] testa = { "APP", idPendenza, DOMINIO, "", "DIRITTI", "", "causale" };
		System.arraycopy(testa, 0, colonne, 0, testa.length);
		colonne[12] = importo;
		colonne[14] = "2027-12-31";
		colonne[16] = "F";
		colonne[17] = "RSSMRA80A01H501U";
		colonne[18] = "Mario Rossi";
		colonne[27] = "1";
		colonne[28] = importo;
		colonne[29] = "voce";
		colonne[30] = "IT60X0542811101000000123456";
		colonne[32] = "ALTRO";
		colonne[33] = "1";
		return String.join(",", colonne);
	}

	/** Collega la pendenza (creata se assente) a debitore e documento del modello delle posizioni. */
	private void debitoreEDocumento(String idPendenza, String codDocumento) {
		if (this.versamentoRepository.findByIdApplicazioneAndCodVersamentoEnte(7L, idPendenza).isEmpty()) {
			pendenzaEsistente(idPendenza, 3L, "NON_ESEGUITO");
		}
		Long id = this.versamentoRepository.findByIdApplicazioneAndCodVersamentoEnte(7L, idPendenza).get().getId();
		this.jdbc.update("UPDATE versamenti SET id_opzione_pagamento = ?, id_tipo_versamento = 1, "
				+ "numero_avviso = CASE WHEN cod_versamento_ente = 'NUOVA' THEN '301000000000000001' ELSE '33' END "
				+ "WHERE id = ?", id, id);
		this.jdbc.update("INSERT INTO documenti (id, cod_documento, descrizione, id_applicazione, id_dominio) "
				+ "VALUES (?, ?, 'd', 7, 3)", id, codDocumento);
		this.jdbc.update("INSERT INTO debitori VALUES (?, 'F', 'RSSMRA80A01H501U', 'Mario Rossi', 'Via Roma', '1', "
				+ "'00100', 'Roma', 'RM', 'IT', 'm@example.org', '333')", id);
		this.jdbc.update("INSERT INTO pd_debitori (id, id_documento, id_debitore) VALUES (?, ?, ?)", id, id, id);
		this.jdbc.update("INSERT INTO opzioni_pagamento (id, id_pd_debitore) VALUES (?, ?)", id, id);
	}

	private Tracciato tracciatoCsv(String csv) {
		Tracciato tracciato = tracciato(csv);
		tracciato.setFormato(FormatoTracciato.CSV);
		tracciato.setFileNameRichiesta("tracciato.csv");
		return this.tracciatoRepository.save(tracciato);
	}

	@Test
	void tipoPendenzaRicavatoDallaVoceConRipiegoSeNonCensito() throws Exception {
		this.jdbc.update("INSERT INTO tipi_versamento (id, cod_tipo_versamento, descrizione, abilitato) "
				+ "VALUES (1, 'IMU', 'IMU', true)");
		Tracciato tracciato = tracciato("{\"idTracciato\":\"T\",\"idDominio\":\"" + DOMINIO + "\",\"inserimenti\":["
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"CENSITO\",\"voci\":[{\"codEntrata\":\"IMU\"}]},"
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"NON-CENSITO\",\"voci\":[{\"codEntrata\":\"TARI\"}]}]}");

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals("IMU", this.objectMapper.readTree(chiamata("/v2/pendenze/APP/CENSITO").corpo())
				.path("idTipoPendenza").asString());
		assertEquals("LIBERO", this.objectMapper.readTree(chiamata("/v2/pendenze/APP/NON-CENSITO").corpo())
				.path("idTipoPendenza").asString());
		assertEquals(2, operazioni(tracciato).size());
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
	void rifiutoConCodiceDiEsitoRiportatoNellaRiga() throws Exception {
		comportamento = c -> {
			int stato = c.path().endsWith("/P1") ? 403 : 500;
			String codice = c.path().endsWith("/P1") ? "VER_022" : "VER_028";
			return new Risposta(stato, "{\"status\":" + stato + ",\"detail\":\"motivo\",\"codice\":\"" + codice
					+ "\",\"categoria\":\"RICHIESTA\",\"descrizione\":\"Richiesta non valida\"}");
		};
		Tracciato tracciato = tracciato("{\"idTracciato\":\"T\",\"inserimenti\":["
				+ "{\"idA2A\":\"APP\",\"idPendenza\":\"P1\"},{\"idA2A\":\"APP\",\"idPendenza\":\"P2\"}]}");

		assertEquals(BatchStatus.COMPLETED, esegui().getStatus());

		assertEquals(List.of("VER_022: motivo", "VER_028: motivo"),
				operazioni(tracciato).stream().map(Operazione::getDettaglioEsito).toList());
		JsonNode esito = this.objectMapper.readTree(ricarica(tracciato).getRawEsito()).path("inserimenti").get(0);
		assertEquals("VER_022", esito.path("esito").asString());
		assertEquals("VER_022: motivo", esito.path("descrizioneEsito").asString());
		assertEquals(this.objectMapper.readTree("{\"categoria\":\"RICHIESTA\",\"codice\":\"VER_022\","
				+ "\"descrizione\":\"Richiesta non valida\",\"dettaglio\":\"motivo\"}"), esito.path("dati"));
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
				.datiRisposta("{\"stato\":\"SCARTATO\",\"numero\":1}".getBytes(StandardCharsets.UTF_8))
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
