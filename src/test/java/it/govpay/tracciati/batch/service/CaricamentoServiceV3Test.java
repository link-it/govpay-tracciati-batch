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
package it.govpay.tracciati.batch.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.PendenzeApiSenzaRispostaException;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import it.govpay.tracciati.batch.step.caricamento.TracciatoV3Reader;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class CaricamentoServiceV3Test {

	private static final String POSIZIONI = "/posizioni-debitorie/{idA2A}";
	private static final String POSIZIONE = POSIZIONI + "/{idPosizione}";
	private static final String IUPD = "A12345678901D1";

	private final ObjectMapper objectMapper = JsonMapper.builder().build();
	private final List<Chiamata> chiamate = new ArrayList<>();
	private Function<Chiamata, RispostaPendenze> risposte;
	private CaricamentoServiceV3 service;
	private final Tracciato tracciato = Tracciato.builder().id(7L).codDominio("12345678901").build();

	record Chiamata(String metodo, Object corpo, String path, List<Object> variabili) {
	}

	/** Client che registra le chiamate e risponde come indicato dal test. */
	private class ClientFinto extends PendenzeApiClient {

		ClientFinto() {
			super(CaricamentoServiceV3Test.this.objectMapper, "", "", "", "", 1000, 1000);
		}

		@Override
		public RispostaPendenze v3(HttpMethod metodo, Object corpo, String operatore, String path,
				Object... variabili) {
			return registra(new Chiamata(metodo.name(), corpo, path, Arrays.asList(variabili)));
		}

		@Override
		public RispostaPendenze patch(String idA2A, String idPendenza, List<tools.jackson.databind.node.ObjectNode> operazioni,
				String operatore) {
			return registra(new Chiamata("PATCH_V2", operazioni, "/pendenze/{idA2A}/{idPendenza}",
					List.of(idA2A, idPendenza)));
		}

		private RispostaPendenze registra(Chiamata chiamata) {
			CaricamentoServiceV3Test.this.chiamate.add(chiamata);
			return CaricamentoServiceV3Test.this.risposte.apply(chiamata);
		}
	}

	@BeforeEach
	void prepara() {
		OperatoreTracciato operatore = mock(OperatoreTracciato.class);
		when(operatore.principal(this.tracciato)).thenReturn("operatore");
		this.risposte = c -> risposta(200, "{}");
		this.service = new CaricamentoServiceV3(new ClientFinto(), this.objectMapper, operatore);
	}

	private static RispostaPendenze risposta(int stato, String corpo) {
		return new RispostaPendenze(stato, corpo.getBytes(StandardCharsets.UTF_8));
	}

	private OperazioneTracciatoV3 operazione(String campi) {
		String json = "{\"versione\":3,\"idDominio\":\"12345678901\",\"operazioni\":[{\"id\":\"1\",\"idA2A\":\"A\","
				+ campi + "}]}";
		OperazioneTracciatoV3 operazione = new TracciatoV3Reader(this.objectMapper)
				.leggi(Tracciato.builder().codDominio("12345678901").rawRichiesta(json.getBytes(StandardCharsets.UTF_8))
						.build())
				.get(0);
		assertNull(operazione.getErrore());
		return operazione;
	}

	/** Posizione con due opzioni PIANO_RATEALE (una annullata) e una SOLUZIONE_UNICA. */
	private static final String POSIZIONE_LETTA = "{\"debitori\":[{\"soggetto\":{\"identificativo\":\"RSS\"},"
			+ "\"opzioniPagamento\":[{\"idOpzionePagamento\":\"uuid-vecchio\",\"tipologia\":\"PIANO_RATEALE\",\"stato\":\"ANNULLATA\"},"
			+ "{\"idOpzionePagamento\":\"uuid-piano\",\"tipologia\":\"PIANO_RATEALE\",\"stato\":\"DISPONIBILE\"},"
			+ "{\"idOpzionePagamento\":\"uuid-unica\",\"tipologia\":\"SOLUZIONE_UNICA\",\"stato\":\"DISPONIBILE\"}]}]}";

	// ── scritture sulla posizione ───────────────────────────────────────────

	@Test
	void addPosizioneInviaLaRichiestaComeNelFileEPortaLaRispostaNegliEsiti() {
		this.risposte = c -> risposta(201, "{\"idPosizioneDebitoria\":\"" + IUPD + "\"}");

		EsitoCaricamento esito = this.service.esegui(
				operazione("\"tipo\":\"ADD_POSIZIONE\",\"richiesta\":{\"codDocumento\":\"D1\",\"descrizione\":\"x\"}"),
				this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_OK, esito.getStato());
		assertEquals(1, this.chiamate.size());
		Chiamata chiamata = this.chiamate.get(0);
		assertEquals("POST", chiamata.metodo());
		assertEquals(POSIZIONI, chiamata.path());
		assertEquals(List.of("A"), chiamata.variabili());
		assertEquals("12345678901", ((tools.jackson.databind.JsonNode) chiamata.corpo()).path("idDominio").asString());
		assertEquals(IUPD, ((tools.jackson.databind.JsonNode) esito.getDati()).path("idPosizioneDebitoria").asString());
	}

	@Test
	void patchEDebitoreUsanoLIupdComposto() {
		this.service.esegui(operazione("\"tipo\":\"PATCH_POSIZIONE\",\"codDocumento\":\"D1\","
				+ "\"patch\":[{\"op\":\"replace\",\"path\":\"/descrizione\",\"value\":\"z\"}]"), this.tracciato);
		this.service.esegui(operazione("\"tipo\":\"DEL_DEBITORE\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\""),
				this.tracciato);
		this.service.esegui(operazione("\"tipo\":\"PATCH_DEBITORE\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
				+ "\"patch\":[{\"op\":\"replace\",\"path\":\"/soggetto/email\",\"value\":\"a@b.it\"}]"), this.tracciato);
		this.service.esegui(operazione("\"tipo\":\"ADD_DEBITORE\",\"codDocumento\":\"D1\",\"richiesta\":{}"),
				this.tracciato);

		assertEquals("PATCH", this.chiamate.get(0).metodo());
		assertEquals(List.of("A", IUPD), this.chiamate.get(0).variabili());
		assertEquals("DELETE", this.chiamate.get(1).metodo());
		assertNull(this.chiamate.get(1).corpo());
		assertEquals(List.of("A", IUPD, "RSS"), this.chiamate.get(1).variabili());
		assertEquals(List.of("A", IUPD, "RSS"), this.chiamate.get(2).variabili());
		assertEquals("POST", this.chiamate.get(3).metodo());
		assertEquals(POSIZIONE + "/debitori", this.chiamate.get(3).path());
	}

	@Test
	void addOpzioneInviaLElencoDelContrattoCosi() {
		this.service.esegui(operazione("\"tipo\":\"ADD_OPZIONE\",\"codDocumento\":\"D1\",\"richiesta\":["
				+ "{\"identificativoDebitore\":\"RSS\",\"opzionePagamento\":{\"tipologia\":\"SOLUZIONE_UNICA\"}},"
				+ "{\"identificativoDebitore\":\"BNC\",\"opzionePagamento\":{\"tipologia\":\"SOLUZIONE_UNICA\"}}]"),
				this.tracciato);

		tools.jackson.databind.JsonNode elenco = (tools.jackson.databind.JsonNode) this.chiamate.get(0).corpo();
		assertEquals("POST", this.chiamate.get(0).metodo());
		assertTrue(elenco.isArray());
		assertEquals(2, elenco.size());
		assertEquals("RSS", elenco.get(0).path("identificativoDebitore").asString());
		assertEquals("BNC", elenco.get(1).path("identificativoDebitore").asString());
		assertEquals("SOLUZIONE_UNICA", elenco.get(1).path("opzionePagamento").path("tipologia").asString());
	}

	// ── opzioni ─────────────────────────────────────────────────────────────

	@Test
	void annullaOpzioneIgnoraLeOpzioniAnnullateELaRisolveDaDebitoreETipologia() {
		this.risposte = c -> c.metodo().equals("GET") ? risposta(200, POSIZIONE_LETTA) : risposta(200, "{}");

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_OPZIONE\",\"codDocumento\":\"D1\","
				+ "\"debitore\":\"rss\",\"tipologia\":\"PIANO_RATEALE\""), this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_OK, esito.getStato());
		assertEquals(2, this.chiamate.size());
		assertEquals("GET", this.chiamate.get(0).metodo());
		Chiamata patch = this.chiamate.get(1);
		assertEquals("PATCH", patch.metodo());
		assertEquals(List.of("A", IUPD, "uuid-piano"), patch.variabili());
		tools.jackson.databind.JsonNode corpo = (tools.jackson.databind.JsonNode) patch.corpo();
		assertEquals("replace", corpo.get(0).path("op").asString());
		assertEquals("/stato", corpo.get(0).path("path").asString());
		assertEquals("ANNULLATA", corpo.get(0).path("value").asString());
	}

	@Test
	void ripristinaOpzioneUsaLIdentificativoSenzaLeggereLaPosizione() {
		this.service.esegui(operazione("\"tipo\":\"RIPR_OPZIONE\",\"codDocumento\":\"D1\","
				+ "\"idOpzionePagamento\":\"uuid-vecchio\""), this.tracciato);

		assertEquals(1, this.chiamate.size());
		assertEquals(List.of("A", IUPD, "uuid-vecchio"), this.chiamate.get(0).variabili());
		assertEquals("DISPONIBILE",
				((tools.jackson.databind.JsonNode) this.chiamate.get(0).corpo()).get(0).path("value").asString());
	}

	@Test
	void sendOpzioneInviaIlPatchDelFile() {
		this.risposte = c -> c.metodo().equals("GET") ? risposta(200, POSIZIONE_LETTA) : risposta(200, "{}");
		this.service.esegui(operazione("\"tipo\":\"SEND_OPZIONE\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
				+ "\"tipologia\":\"SOLUZIONE_UNICA\",\"patch\":[{\"op\":\"replace\",\"path\":\"/sendAbilitato\","
				+ "\"value\":true}]"), this.tracciato);

		assertEquals(List.of("A", IUPD, "uuid-unica"), this.chiamate.get(1).variabili());
		assertEquals("/sendAbilitato",
				((tools.jackson.databind.JsonNode) this.chiamate.get(1).corpo()).get(0).path("path").asString());
	}

	@Test
	void addPendenzaUsaLOpzioneRisolta() {
		this.risposte = c -> c.metodo().equals("GET") ? risposta(200, POSIZIONE_LETTA) : risposta(201, "{}");
		this.service.esegui(operazione("\"tipo\":\"ADD_PENDENZA\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
				+ "\"tipologia\":\"PIANO_RATEALE\",\"richiesta\":{\"idPendenza\":\"P9\"}"), this.tracciato);

		Chiamata chiamata = this.chiamate.get(1);
		assertEquals(POSIZIONE + "/opzioni-pagamento/{idOpzione}/pendenze", chiamata.path());
		assertEquals(List.of("A", IUPD, "uuid-piano"), chiamata.variabili());
	}

	@Test
	void conPiuOpzioniNonAnnullateDellaStessaTipologiaNonScrive() {
		this.risposte = c -> risposta(200, "{\"debitori\":[{\"soggetto\":{\"identificativo\":\"RSS\"},"
				+ "\"opzioniPagamento\":[{\"idOpzionePagamento\":\"a\",\"tipologia\":\"PIANO_RATEALE\",\"stato\":\"DISPONIBILE\"},"
				+ "{\"idOpzionePagamento\":\"b\",\"tipologia\":\"PIANO_RATEALE\",\"stato\":\"ATTIVATA\"}]}]}");

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_OPZIONE\",\"codDocumento\":\"D1\","
				+ "\"debitore\":\"RSS\",\"tipologia\":\"PIANO_RATEALE\""), this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertTrue(esito.getDettaglioEsito().contains("2 opzioni di pagamento PIANO_RATEALE non annullate"));
		assertFalse(esito.isIncerto());
		assertEquals(1, this.chiamate.size(), "solo la lettura");
	}

	@Test
	void senzaOpzioneNonAnnullataNonScrive() {
		this.risposte = c -> risposta(200, POSIZIONE_LETTA);

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_OPZIONE\",\"codDocumento\":\"D1\","
				+ "\"debitore\":\"RSS\",\"tipologia\":\"SOLUZIONE_UNICA_ENTRO\""), this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertTrue(esito.getDettaglioEsito().contains("non ha un'opzione di pagamento SOLUZIONE_UNICA_ENTRO"));
		assertEquals(1, this.chiamate.size());
	}

	@Test
	void debitoreAssenteNonScrive() {
		this.risposte = c -> risposta(200, POSIZIONE_LETTA);

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_OPZIONE\",\"codDocumento\":\"D1\","
				+ "\"debitore\":\"ALTRO\",\"tipologia\":\"PIANO_RATEALE\""), this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertTrue(esito.getDettaglioEsito().contains("[ALTRO] non e' nella posizione debitoria"));
	}

	@Test
	void lettura404DellaPosizioneEILMotivoDellEsito() {
		this.risposte = c -> risposta(404, "{\"detail\":\"posizione inesistente\"}");

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_OPZIONE\",\"codDocumento\":\"D1\","
				+ "\"debitore\":\"RSS\",\"tipologia\":\"PIANO_RATEALE\""), this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertEquals("posizione inesistente", esito.getDettaglioEsito());
	}

	// ── pendenze ────────────────────────────────────────────────────────────

	@Test
	void putPendenzaUsaLeApiV3() {
		this.service.esegui(operazione("\"tipo\":\"PUT_PENDENZA\",\"idPendenza\":\"P1\",\"richiesta\":{\"importo\":1}"),
				this.tracciato);

		Chiamata chiamata = this.chiamate.get(0);
		assertEquals("PUT", chiamata.metodo());
		assertEquals("/pendenze/{idA2A}/{idPendenza}", chiamata.path());
		assertEquals(List.of("A", "P1"), chiamata.variabili());
	}

	@Test
	void annullaERipristinaPendenzaUsanoLoStatoDelWrapperV2() {
		this.service.esegui(operazione("\"tipo\":\"ANNULLA_PEND\",\"idPendenza\":\"P1\""), this.tracciato);
		this.service.esegui(operazione("\"tipo\":\"RIPR_PEND\",\"idPendenza\":\"P1\""), this.tracciato);

		@SuppressWarnings("unchecked")
		List<tools.jackson.databind.node.ObjectNode> annulla = (List<tools.jackson.databind.node.ObjectNode>) this.chiamate
				.get(0).corpo();
		@SuppressWarnings("unchecked")
		List<tools.jackson.databind.node.ObjectNode> ripristina = (List<tools.jackson.databind.node.ObjectNode>) this.chiamate
				.get(1).corpo();
		assertEquals("PATCH_V2", this.chiamate.get(0).metodo());
		assertEquals("ANNULLATA", annulla.get(0).path("value").asString());
		assertEquals("/stato", annulla.get(0).path("path").asString());
		assertEquals("NON_ESEGUITA", ripristina.get(0).path("value").asString());
	}

	// ── esiti negativi ──────────────────────────────────────────────────────

	@Test
	void ilRifiutoDiPendenzeApiRiportaIlMotivoEIdentificaLaPendenza() {
		this.risposte = c -> risposta(409, "{\"detail\":\"l'annullamento per singola pendenza non e' supportato\"}");

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_PEND\",\"idPendenza\":\"P1\""),
				this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertEquals("l'annullamento per singola pendenza non e' supportato", esito.getDettaglioEsito());
		assertEquals("P1", esito.getCodVersamentoEnte());
		assertFalse(esito.isIncerto());
	}

	@Test
	void unaRispostaDelServerEUnEsitoIncerto() {
		this.risposte = c -> risposta(503, "");

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_PEND\",\"idPendenza\":\"P1\""),
				this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertTrue(esito.isIncerto());
		assertTrue(esito.getDettaglioEsito().startsWith("Esito incerto"));
	}

	@Test
	void nessunaRispostaDopoLInvioEUnEsitoIncerto() {
		this.risposte = c -> {
			throw new PendenzeApiSenzaRispostaException("Esito incerto, l'operazione potrebbe essere stata eseguita: timeout");
		};

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_PEND\",\"idPendenza\":\"P1\""),
				this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertTrue(esito.isIncerto());
	}

	@Test
	void unaRichiestaNonPartitaNonEIncerta() {
		this.risposte = c -> {
			throw new PendenzeApiSenzaRispostaException("govpay-pendenze-api non raggiungibile: rifiutata");
		};

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_PEND\",\"idPendenza\":\"P1\""),
				this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertFalse(esito.isIncerto());
		assertNotNull(esito.getDettaglioEsito());
	}

	@Test
	void unErroreImprevistoEUnEsitoNegativoIncerto() {
		this.risposte = c -> {
			throw new IllegalStateException("guasto");
		};

		EsitoCaricamento esito = this.service.esegui(operazione("\"tipo\":\"ANNULLA_PEND\",\"idPendenza\":\"P1\""),
				this.tracciato);

		assertEquals(StatoOperazione.ESEGUITO_KO, esito.getStato());
		assertTrue(esito.isIncerto());
		assertTrue(esito.getDettaglioEsito().contains("guasto"));
	}

	// ── posizione di una pendenza esistente ─────────────────────────────────

	@Test
	void ilCodiceDocumentoDellaPendenzaEsistenteSiLeggeDallaSuaPosizione() {
		this.risposte = c -> risposta(200, "{\"idDominio\":\"12345678901\","
				+ "\"posizioneDebitoria\":{\"idPosizioneDebitoria\":\"A12345678901D5\"}}");

		CaricamentoServiceV3.PosizionePendenza posizione = this.service.posizioneDellaPendenza(this.tracciato, "A", "P1");

		assertEquals("D5", posizione.codDocumento());
		assertFalse(posizione.fuoriDominio());
		assertEquals("GET", this.chiamate.get(0).metodo());
		assertEquals(List.of("A", "P1"), this.chiamate.get(0).variabili());
	}

	@Test
	void unaPendenzaDiUnAltroDominioESegnalata() {
		this.risposte = c -> risposta(200, "{\"idDominio\":\"99999999999\","
				+ "\"posizioneDebitoria\":{\"idPosizioneDebitoria\":\"A99999999999D5\"}}");

		CaricamentoServiceV3.PosizionePendenza posizione = this.service.posizioneDellaPendenza(this.tracciato, "A", "P1");

		assertTrue(posizione.fuoriDominio());
		assertNull(posizione.codDocumento());
	}

	@Test
	void unaPendenzaDiUnAltroDominioSiRiconoscePureDalLIupdSenzaIdDominio() {
		this.risposte = c -> risposta(200,
				"{\"posizioneDebitoria\":{\"idPosizioneDebitoria\":\"A99999999999D5\"}}");

		assertTrue(this.service.posizioneDellaPendenza(this.tracciato, "A", "P1").fuoriDominio());
	}

	@Test
	void senzaLetturaRiuscitaNonSiConoscePosizioneDellaPendenza() {
		this.risposte = c -> risposta(404, "{}");

		CaricamentoServiceV3.PosizionePendenza posizione = this.service.posizioneDellaPendenza(this.tracciato, "A", "P1");

		assertNull(posizione.codDocumento());
		assertFalse(posizione.fuoriDominio());
	}

	@Test
	void unaPendenzaSenzaPosizioneNonHaCodiceDocumento() {
		this.risposte = c -> risposta(200, "{\"idPendenza\":\"P1\"}");

		assertNull(this.service.posizioneDellaPendenza(this.tracciato, "A", "P1").codDocumento());
	}
}
