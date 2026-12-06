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
package it.govpay.tracciati.batch.stampe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpMethod;

import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.service.OperatoreTracciato;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class PianificazioneStampeV3Test {

	private static final String POSIZIONE = "/posizioni-debitorie/{idA2A}/{idPosizione}";
	private static final String PENDENZA = "/pendenze/{idA2A}/{idPendenza}";

	private final ObjectMapper objectMapper = JsonMapper.builder().build();
	private final Tracciato tracciato = Tracciato.builder().id(7L).codDominio("12345678901").build();
	private final List<Operazione> operazioni = new ArrayList<>();
	private final List<String> letture = new ArrayList<>();
	private Function<List<Object>, RispostaPendenze> risposte;
	private PianificazioneStampeV3 pianificazione;

	private class ClientFinto extends PendenzeApiClient {

		ClientFinto() {
			super(PianificazioneStampeV3Test.this.objectMapper, "", "", "", "", 1000, 1000);
		}

		@Override
		public RispostaPendenze v3(HttpMethod metodo, Object corpo, String operatore, String path,
				Object... variabili) {
			assertEquals(HttpMethod.GET, metodo);
			PianificazioneStampeV3Test.this.letture.add(path + Arrays.toString(variabili));
			List<Object> chiamata = new ArrayList<>();
			chiamata.add(path);
			chiamata.addAll(Arrays.asList(variabili));
			return PianificazioneStampeV3Test.this.risposte.apply(chiamata);
		}
	}

	@BeforeEach
	void prepara() {
		OperatoreTracciato operatore = mock(OperatoreTracciato.class);
		when(operatore.principal(this.tracciato)).thenReturn("operatore");
		OperazioneRepository repository = mock(OperazioneRepository.class);
		when(repository.findByIdTracciatoOrderByLineaElaborazioneAsc(eq(7L), any(Pageable.class)))
				.thenAnswer(i -> {
					Pageable pagina = i.getArgument(1);
					int da = (int) pagina.getOffset();
					return this.operazioni.subList(Math.min(da, this.operazioni.size()),
							Math.min(da + pagina.getPageSize(), this.operazioni.size()));
				});
		this.risposte = c -> risposta(200, "{}");
		this.pianificazione = new PianificazioneStampeV3(repository, new ClientFinto(), operatore,
				this.objectMapper);
	}

	private static RispostaPendenze risposta(int stato, String corpo) {
		return new RispostaPendenze(stato, corpo.getBytes(StandardCharsets.UTF_8));
	}

	private void operazione(TipoOperazione tipo, StatoOperazione stato, String json) {
		this.operazioni.add(Operazione.builder().idTracciato(7L).lineaElaborazione(this.operazioni.size() + 1L)
				.tipoOperazione(tipo).stato(stato).datiRichiesta(json.getBytes(StandardCharsets.UTF_8)).build());
	}

	private void ok(TipoOperazione tipo, String json) {
		operazione(tipo, StatoOperazione.ESEGUITO_OK, json);
	}

	private static String posizioneCon(String... identificativi) {
		StringBuilder debitori = new StringBuilder();
		for (String identificativo : identificativi) {
			debitori.append(debitori.length() == 0 ? "" : ",")
					.append("{\"soggetto\":{\"identificativo\":\"").append(identificativo).append("\"}}");
		}
		return "{\"debitori\":[" + debitori + "]}";
	}

	private static List<String> debitori(PianoStampe piano) {
		return piano.richieste().stream().map(RichiestaAvviso::idDebitore).toList();
	}

	@Test
	void laPosizioneCreataStampaTuttiISuoiDebitori() {
		ok(TipoOperazione.ADD_POSIZIONE,
				"{\"id\":\"1\",\"idA2A\":\"A\",\"richiesta\":{\"codDocumento\":\"D1\"},"
						+ "\"personalizzazioneAvviso\":{\"linguaSecondaria\":\"en\"}}");
		this.risposte = c -> risposta(200, posizioneCon("RSS", "BNC"));

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertEquals(List.of("RSS", "BNC"), debitori(piano));
		assertEquals(List.of("A12345678901D1"),
				piano.richieste().stream().map(RichiestaAvviso::idPosizioneDebitoria).distinct().toList());
		assertEquals("en", piano.richieste().get(0).personalizzazione().path("linguaSecondaria").asString());
		assertEquals(0, piano.nonTrovate());
		assertEquals(List.of("/posizioni-debitorie/{idA2A}/{idPosizione}[A, A12345678901D1]"), this.letture);
	}

	@Test
	void ilNomeDelFileEDistintoPerOgniAvviso() {
		ok(TipoOperazione.ADD_POSIZIONE, "{\"idA2A\":\"A\",\"richiesta\":{\"codDocumento\":\"D1\"}}");
		this.risposte = c -> risposta(200, posizioneCon("RSS", "BNC"));

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertEquals(List.of("12345678901_DOC_D1", "12345678901_DOC_D1_2"),
				piano.richieste().stream().map(RichiestaAvviso::nomeFile).toList());
	}

	@Test
	void unaOperazioneSuUnDebitoreStampaSoloQuelDebitoreSenzaLeggere() {
		ok(TipoOperazione.ADD_PENDENZA, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\"}");
		ok(TipoOperazione.ANNULLA_OPZIONE,
				"{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\",\"tipologia\":\"PIANO_RATEALE\"}");

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertEquals(List.of("RSS"), debitori(piano));
		assertTrue(this.letture.isEmpty());
	}

	@Test
	void ilDebitoreAggiuntoEStampatoUnaVolta() {
		ok(TipoOperazione.ADD_DEBITORE,
				"{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"richiesta\":{\"soggetto\":{\"identificativo\":\"BNC\"}}}");
		ok(TipoOperazione.ADD_PENDENZA, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"BNC\"}");

		assertEquals(List.of("BNC"), debitori(this.pianificazione.pianifica(this.tracciato)));
	}

	@Test
	void ilDebitoreRimossoNonEStampato() {
		ok(TipoOperazione.DEL_DEBITORE, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\"}");

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertTrue(piano.richieste().isEmpty());
		assertEquals(0, piano.nonTrovate());
	}

	@Test
	void ilNuovoIdentificativoDopoLaModificaDelDebitoreEQuelloStampato() {
		ok(TipoOperazione.PATCH_DEBITORE, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
				+ "\"patch\":[{\"op\":\"replace\",\"path\":\"/soggetto/identificativo\",\"value\":\"NUOVO\"}]}");

		assertEquals(List.of("NUOVO"), debitori(this.pianificazione.pianifica(this.tracciato)));
	}

	@Test
	void leOperazioniNonRiuscitePerDebitoriNonGeneranoAvvisi() {
		operazione(TipoOperazione.ADD_POSIZIONE, StatoOperazione.ESEGUITO_KO,
				"{\"idA2A\":\"A\",\"richiesta\":{\"codDocumento\":\"D1\"}}");

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertTrue(piano.richieste().isEmpty());
		assertTrue(this.letture.isEmpty());
	}

	@Test
	void lePendenzeIndicatePerIdentificativoRisolvonoPosizioneEDebitoreUnaSolaVolta() {
		ok(TipoOperazione.ANNULLA_PEND, "{\"idA2A\":\"A\",\"idPendenza\":\"P1\"}");
		ok(TipoOperazione.RIPR_PEND, "{\"idA2A\":\"A\",\"idPendenza\":\"P1\"}");
		this.risposte = c -> risposta(200, "{\"posizioneDebitoria\":{\"idPosizioneDebitoria\":\"A12345678901D9\"},"
				+ "\"debitore\":{\"identificativo\":\"RSS\"}}");

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertEquals(List.of("RSS"), debitori(piano));
		assertEquals("A12345678901D9", piano.richieste().get(0).idPosizioneDebitoria());
		assertEquals(1, this.letture.size());
	}

	@Test
	void unaLetturaNonRiuscitaContaComeStampaNegativa() {
		ok(TipoOperazione.PUT_PENDENZA, "{\"idA2A\":\"A\",\"idPendenza\":\"P1\",\"richiesta\":{}}");
		ok(TipoOperazione.ADD_POSIZIONE, "{\"idA2A\":\"A\",\"richiesta\":{\"codDocumento\":\"D1\"}}");
		this.risposte = c -> risposta(500, "{}");

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertTrue(piano.richieste().isEmpty());
		assertEquals(2, piano.nonTrovate());
	}

	@Test
	void senzaPersonalizzazioneLAvvisoEInItaliano() {
		ok(TipoOperazione.ADD_PENDENZA, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\"}");

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertTrue(piano.richieste().get(0).personalizzazione().isEmpty());
	}

	@Test
	void ilDebitoreModificatoERimossoNonEStampato() {
		ok(TipoOperazione.PATCH_DEBITORE, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
				+ "\"patch\":[{\"op\":\"replace\",\"path\":\"/soggetto/anagrafica\",\"value\":\"Nuovo nome\"}]}");
		ok(TipoOperazione.DEL_DEBITORE, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"rss\"}");

		assertTrue(this.pianificazione.pianifica(this.tracciato).richieste().isEmpty());
	}

	@Test
	void ilDebitoreRinominatoESostituitoNegliObiettiviPrecedenti() {
		ok(TipoOperazione.ADD_PENDENZA, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\"}");
		ok(TipoOperazione.PATCH_DEBITORE, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
				+ "\"patch\":[{\"op\":\"replace\",\"path\":\"/soggetto/identificativo\",\"value\":\"NUOVO\"}]}");

		assertEquals(List.of("NUOVO"), debitori(this.pianificazione.pianifica(this.tracciato)));
	}

	@Test
	void unaPendenzaChePiuNonEsisteNonContaComeStampaNegativa() {
		ok(TipoOperazione.ANNULLA_PEND, "{\"idA2A\":\"A\",\"idPendenza\":\"P1\"}");
		this.risposte = c -> risposta(404, "{}");

		PianoStampe piano = this.pianificazione.pianifica(this.tracciato);

		assertTrue(piano.richieste().isEmpty());
		assertEquals(0, piano.nonTrovate());
	}

	@Test
	void leOpzioniAggiunteStampanoTuttiIDebitoriDellaPosizione() {
		ok(TipoOperazione.ADD_OPZIONE, "{\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"richiesta\":["
				+ "{\"identificativoDebitore\":\"RSS\"},{\"identificativoDebitore\":\"BNC\"}]}");
		this.risposte = c -> risposta(200, posizioneCon("RSS", "BNC"));

		assertEquals(List.of("RSS", "BNC"), debitori(this.pianificazione.pianifica(this.tracciato)));
	}
}
