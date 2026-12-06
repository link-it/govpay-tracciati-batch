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
package it.govpay.tracciati.batch.step.caricamento;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SimpleAsyncTaskExecutor;

import it.govpay.tracciati.batch.config.BatchProperties;
import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.FaultEsito;
import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.service.CaricamentoServiceV3;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class EsecuzioneCaricamentoV3Test {

	private static final String POSIZIONE = "{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\",\"richiesta\":"
			+ "{\"codDocumento\":\"D1\",\"debitori\":[{\"soggetto\":{\"identificativo\":\"RSS\"},\"opzioniPagamento\":"
			+ "[{\"tipologia\":\"PIANO_RATEALE\",\"pendenze\":[{\"idPendenza\":\"P1\"}]}]}]}}";

	private final ObjectMapper objectMapper = JsonMapper.builder().build();
	private final Tracciato tracciato = Tracciato.builder().id(7L).codDominio("12345678901").build();
	private final List<String> eseguite = Collections.synchronizedList(new ArrayList<>());
	private final List<Operazione> salvate = Collections.synchronizedList(new ArrayList<>());
	private final List<Object[]> registrate = new ArrayList<>();
	private List<String> letture;
	private List<String> fuoriDominio;
	private Function<OperazioneTracciatoV3, EsitoCaricamento> esiti;
	private EsecuzioneCaricamentoV3 esecuzione;

	@BeforeEach
	void prepara() {
		this.esiti = op -> EsitoCaricamento.builder().stato(StatoOperazione.ESEGUITO_OK).build();
		CaricamentoServiceV3 service = mock(CaricamentoServiceV3.class);
		this.letture = new ArrayList<>();
		this.fuoriDominio = new ArrayList<>();
		when(service.posizioneDellaPendenza(any(), any(), any())).thenAnswer(invocazione -> {
			String idPendenza = invocazione.getArgument(2);
			this.letture.add(idPendenza);
			return this.fuoriDominio.contains(idPendenza) ? new CaricamentoServiceV3.PosizionePendenza(null, true)
					: new CaricamentoServiceV3.PosizionePendenza("D5", false);
		});
		when(service.esegui(any(), any())).thenAnswer(invocazione -> {
			OperazioneTracciatoV3 operazione = invocazione.getArgument(0);
			this.eseguite.add(operazione.getId());
			return this.esiti.apply(operazione);
		});
		OperazioneRepository repository = mock(OperazioneRepository.class);
		when(repository.findByIdTracciatoAndLineaElaborazione(anyLong(), anyLong())).thenReturn(Optional.empty());
		when(repository.save(any())).thenAnswer(invocazione -> {
			Operazione operazione = invocazione.getArgument(0);
			this.salvate.add(operazione);
			return operazione;
		});
		when(repository.findEsitiLinee(anyLong())).thenAnswer(invocazione -> this.registrate);
		this.esecuzione = new EsecuzioneCaricamentoV3(service, repository, new BatchProperties(), this.objectMapper);
	}

	private List<OperazioneTracciatoV3> operazioni(String... operazioni) {
		String json = "{\"versione\":3,\"idDominio\":\"12345678901\",\"operazioni\":[" + String.join(",", operazioni)
				+ "]}";
		return new TracciatoV3Reader(this.objectMapper).leggi(Tracciato.builder().codDominio("12345678901")
				.rawRichiesta(json.getBytes(StandardCharsets.UTF_8)).build());
	}

	private static String op(String id, String tipo, String campi) {
		return "{\"id\":\"" + id + "\",\"tipo\":\"" + tipo + "\",\"idA2A\":\"A\"" + (campi.isEmpty() ? "" : "," + campi)
				+ "}";
	}

	private static EsitoCaricamento ko(String dettaglio, boolean incerto) {
		EsitoCaricamento esito = EsitoCaricamento.ko(FaultEsito.richiestaNonValida(dettaglio));
		esito.setIncerto(incerto);
		return esito;
	}

	/** Ultima registrazione della linea. */
	private Operazione ultima(long linea) {
		Operazione ultima = null;
		synchronized (this.salvate) {
			for (Operazione operazione : this.salvate) {
				if (operazione.getLineaElaborazione() == linea) {
					ultima = operazione;
				}
			}
		}
		return ultima;
	}

	private void esegui(List<OperazioneTracciatoV3> operazioni) {
		this.esecuzione.esegui(this.tracciato, new TracciatoPendenza(), operazioni, new SimpleAsyncTaskExecutor());
	}

	@Test
	void eseguiLeOperazioniNellOrdineDelFileEPrimaDellaChiamataRegistraLEsitoNonNoto() {
		esegui(operazioni(POSIZIONE, op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]")));

		assertEquals(List.of("1", "2"), this.eseguite);
		List<Operazione> linea1 = this.salvate.stream().filter(o -> o.getLineaElaborazione() == 1).toList();
		assertEquals(2, linea1.size());
		assertTrue(linea1.get(0).getDettaglioEsito().startsWith("Esito non noto"));
		assertEquals(StatoOperazione.ESEGUITO_OK, ultima(1).getStato());
	}

	@Test
	void chiDipendeDaUnaOperazioneFallitaNonEEseguito() {
		this.esiti = op -> op.getId().equals("1") ? ko("rifiutata", false)
				: EsitoCaricamento.builder().stato(StatoOperazione.ESEGUITO_OK).build();

		esegui(operazioni(POSIZIONE,
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"),
				op("3", "PATCH_POSIZIONE", "\"codDocumento\":\"D2\",\"patch\":[{}]")));

		assertEquals(List.of("1", "3"), this.eseguite.stream().sorted().toList());
		assertEquals(StatoOperazione.ESEGUITO_KO, ultima(2).getStato());
		assertEquals("Non eseguita: l'operazione [1] da cui dipende non e' riuscita", ultima(2).getDettaglioEsito());
		assertEquals(StatoOperazione.ESEGUITO_OK, ultima(3).getStato());
	}

	@Test
	void lEsitoIncertoDiUnaOperazioneHaUnMotivoDistinto() {
		this.esiti = op -> op.getId().equals("1") ? ko("Esito incerto, potrebbe essere stata eseguita", true)
				: EsitoCaricamento.builder().stato(StatoOperazione.ESEGUITO_OK).build();

		esegui(operazioni(POSIZIONE, op("2", "ANNULLA_PEND", "\"idPendenza\":\"P1\"")));

		assertEquals(List.of("1"), this.eseguite);
		assertEquals("Non eseguita: l'operazione [1] da cui dipende ha esito incerto", ultima(2).getDettaglioEsito());
	}

	@Test
	void ilFallimentoSiPropagaAlleOperazioniCheDipendonoDaUnaNonEseguita() {
		this.esiti = op -> ko("rifiutata", false);

		esegui(operazioni(POSIZIONE,
				op("2", "ADD_PENDENZA", "\"codDocumento\":\"D1\",\"debitore\":\"RSS\",\"tipologia\":\"PIANO_RATEALE\","
						+ "\"richiesta\":{\"idPendenza\":\"P2\"}"),
				op("3", "ANNULLA_PEND", "\"idPendenza\":\"P2\"")));

		assertEquals(List.of("1"), this.eseguite);
		assertEquals("Non eseguita: l'operazione [2] da cui dipende non e' riuscita", ultima(3).getDettaglioEsito());
	}

	@Test
	void chiDipendeDaUnaOperazioneScartataNonEEseguito() {
		esegui(operazioni(
				op("1", "ADD_POSIZIONE", "\"richiesta\":{\"codDocumento\":\"D1\"},\"personalizzazioneAvviso\":3"),
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]")));

		assertTrue(this.eseguite.isEmpty());
		assertEquals(StatoOperazione.ESEGUITO_KO, ultima(1).getStato());
		assertTrue(ultima(1).getDettaglioEsito().contains("non è un oggetto"));
		assertEquals("Non eseguita: l'operazione [1] da cui dipende non e' riuscita", ultima(2).getDettaglioEsito());
	}

	@Test
	void unaOperazioneScartataSenzaTipoESalvataComeNonValida() {
		esegui(operazioni("{\"id\":\"1\"}", op("2", "ANNULLA_PEND", "\"idPendenza\":\"P1\"")));

		assertEquals(List.of("2"), this.eseguite);
		assertEquals(it.govpay.tracciati.batch.entity.TipoOperazione.N_V, ultima(1).getTipoOperazione());
		assertEquals(StatoOperazione.ESEGUITO_KO, ultima(1).getStato());
	}

	@Test
	void allaRipartenzaNonRieseguePerLaLineaRegistrataConEsitoNonNotoEBloccaIDipendenti() {
		this.registrate.add(new Object[] { 1L, StatoOperazione.ESEGUITO_KO,
				"Esito non noto, l'operazione potrebbe essere stata eseguita: elaborazione interrotta" });

		esegui(operazioni(POSIZIONE, op("2", "ANNULLA_PEND", "\"idPendenza\":\"P1\"")));

		assertTrue(this.eseguite.isEmpty(), "la linea 1 non e' rieseguita e la 2 dipende da lei");
		assertEquals("Non eseguita: l'operazione [1] da cui dipende ha esito incerto", ultima(2).getDettaglioEsito());
	}

	@Test
	void allaRipartenzaUnaRegistrataFallitaBloccaIDipendenti() {
		this.registrate.add(new Object[] { 1L, StatoOperazione.ESEGUITO_KO, "rifiutata" });

		esegui(operazioni(POSIZIONE, op("2", "ANNULLA_PEND", "\"idPendenza\":\"P1\"")));

		assertTrue(this.eseguite.isEmpty());
		assertEquals("Non eseguita: l'operazione [1] da cui dipende non e' riuscita", ultima(2).getDettaglioEsito());
	}

	@Test
	void conUnaRegistrataRiuscitaIDipendentiProseguono() {
		this.registrate.add(new Object[] { 1L, StatoOperazione.ESEGUITO_OK, null });

		esegui(operazioni(POSIZIONE, op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]")));

		assertEquals(List.of("2"), this.eseguite);
	}

	@Test
	void ilBeanDatiRiportaIlTotaleDelleOperazioni() {
		TracciatoPendenza beanDati = new TracciatoPendenza();
		this.esecuzione.esegui(this.tracciato, beanDati, operazioni(POSIZIONE,
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]")), new SimpleAsyncTaskExecutor());

		assertEquals(2, beanDati.getNumAddTotali());
		assertEquals(0, beanDati.getNumDelTotali());
	}

	@Test
	void conLottiDaUnaOperazioneLeOperazioniDellaStessaPosizioneRestanoInOrdine() {
		BatchProperties proprieta = new BatchProperties();
		proprieta.setCaricamentoChunkSize(1);
		CaricamentoServiceV3 service = mock(CaricamentoServiceV3.class);
		when(service.esegui(any(), any())).thenAnswer(invocazione -> {
			this.eseguite.add(((OperazioneTracciatoV3) invocazione.getArgument(0)).getId());
			return EsitoCaricamento.builder().stato(StatoOperazione.ESEGUITO_OK).build();
		});
		OperazioneRepository repository = mock(OperazioneRepository.class);
		when(repository.findByIdTracciatoAndLineaElaborazione(anyLong(), anyLong())).thenReturn(Optional.empty());
		when(repository.save(any())).thenAnswer(invocazione -> invocazione.getArgument(0));
		when(repository.findEsitiLinee(anyLong())).thenReturn(List.of());

		new EsecuzioneCaricamentoV3(service, repository, proprieta, this.objectMapper).esegui(this.tracciato,
				new TracciatoPendenza(),
				operazioni(op("1", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"),
						op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D2\",\"patch\":[{}]"),
						op("3", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"),
						op("4", "PATCH_POSIZIONE", "\"codDocumento\":\"D2\",\"patch\":[{}]"),
						op("5", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]")),
				new SimpleAsyncTaskExecutor());

		assertEquals(5, this.eseguite.size());
		assertEquals(List.of("1", "3", "5"), this.eseguite.stream().filter(id -> List.of("1", "3", "5").contains(id)).toList());
		assertEquals(List.of("2", "4"), this.eseguite.stream().filter(id -> List.of("2", "4").contains(id)).toList());
	}

	@Test
	void lePendenzeEsistentiSiLeggonoUnaVoltaEDannoLaSequenzaDellaPosizione() {
		this.esecuzione.esegui(this.tracciato, new TracciatoPendenza(), operazioni(
				op("1", "ANNULLA_PEND", "\"idPendenza\":\"X9\""),
				op("2", "RIPR_PEND", "\"idPendenza\":\"X9\""),
				op("3", "PATCH_POSIZIONE", "\"codDocumento\":\"D5\",\"patch\":[{}]")),
				new SimpleAsyncTaskExecutor());

		assertEquals(List.of("X9"), this.letture);
		assertEquals(List.of("1", "2", "3"), this.eseguite);
	}

	@Test
	void unaOperazioneIncompletaNonBloccaLeAltre() {
		this.esecuzione.esegui(this.tracciato, new TracciatoPendenza(), operazioni(
				op("1", "PUT_PENDENZA", "\"richiesta\":{}"),
				op("2", "ANNULLA_PEND", "\"idPendenza\":\"X9\""),
				"{\"id\":\"3\",\"tipo\":\"RIPR_PEND\",\"idPendenza\":\"X8\"}"),
				new SimpleAsyncTaskExecutor());

		assertEquals(List.of("2"), this.eseguite);
		assertEquals(List.of("X9"), this.letture);
		assertEquals(StatoOperazione.ESEGUITO_KO, ultima(1).getStato());
		assertEquals(StatoOperazione.ESEGUITO_KO, ultima(3).getStato());
	}

	@Test
	void unaPendenzaDiUnAltroDominioNonSiScrive() {
		this.fuoriDominio.add("X9");

		this.esecuzione.esegui(this.tracciato, new TracciatoPendenza(), operazioni(
				op("1", "ANNULLA_PEND", "\"idPendenza\":\"X9\""),
				op("2", "RIPR_PEND", "\"idPendenza\":\"X8\"")),
				new SimpleAsyncTaskExecutor());

		assertEquals(List.of("2"), this.eseguite);
		assertEquals(StatoOperazione.ESEGUITO_KO, ultima(1).getStato());
		assertTrue(ultima(1).getDettaglioEsito().contains("non appartiene al dominio del tracciato"));
	}
}
