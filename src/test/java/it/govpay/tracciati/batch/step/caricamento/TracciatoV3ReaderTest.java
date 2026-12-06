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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class TracciatoV3ReaderTest {

	private final ObjectMapper objectMapper = JsonMapper.builder().build();
	private final TracciatoV3Reader reader = new TracciatoV3Reader(this.objectMapper);

	private static Tracciato tracciato(String json) {
		return Tracciato.builder().codDominio("12345678901").rawRichiesta(json.getBytes(StandardCharsets.UTF_8))
				.build();
	}

	private static String file(String operazioni) {
		return "{\"versione\":3,\"idDominio\":\"12345678901\",\"operazioni\":[" + operazioni + "]}";
	}

	private OperazioneTracciatoV3 una(String operazione) {
		List<OperazioneTracciatoV3> lette = this.reader.leggi(tracciato(file(operazione)));
		assertEquals(1, lette.size());
		return lette.get(0);
	}

	// ── versione ────────────────────────────────────────────────────────────

	@Test
	void senzaVersioneEV2() throws Exception {
		assertEquals(VersioneTracciato.V2,
				VersioneTracciato.di(this.objectMapper.readTree("{\"inserimenti\":[],\"annullamenti\":[]}")));
	}

	@Test
	void versione3EV3() throws Exception {
		assertEquals(VersioneTracciato.V3, VersioneTracciato.di(this.objectMapper.readTree("{\"versione\":3}")));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"{\"versione\":2}",
			"{\"versione\":4}",
			"{\"versione\":\"3\"}",
			"{\"versione\":3.0}",
			"{\"versione\":null}",
			"{\"operazioni\":[]}",
			"{\"versione\":3,\"inserimenti\":[]}",
			"{\"versione\":3,\"annullamenti\":[]}" })
	void versioneNonAmmessaERifiutata(String json) throws Exception {
		var contenuto = this.objectMapper.readTree(json);
		assertThrows(IllegalArgumentException.class, () -> VersioneTracciato.di(contenuto));
	}

	// ── file rifiutato per intero ───────────────────────────────────────────

	@Test
	void fileV2NonELettoComeV3() {
		assertThrows(IllegalArgumentException.class,
				() -> this.reader.leggi(tracciato("{\"inserimenti\":[]}")));
	}

	@Test
	void dominioDiversoDalTracciatoRifiuta() {
		String json = "{\"versione\":3,\"idDominio\":\"99999999999\",\"operazioni\":[]}";
		assertThrows(IllegalArgumentException.class, () -> this.reader.leggi(tracciato(json)));
	}

	@Test
	void dominioAssenteRifiuta() {
		assertThrows(IllegalArgumentException.class,
				() -> this.reader.leggi(tracciato("{\"versione\":3,\"operazioni\":[]}")));
	}

	@Test
	void operazioniNonElencoRifiuta() {
		String json = "{\"versione\":3,\"idDominio\":\"12345678901\",\"operazioni\":{}}";
		assertThrows(IllegalArgumentException.class, () -> this.reader.leggi(tracciato(json)));
	}

	@Test
	void elencoVuotoEAmmesso() {
		assertTrue(this.reader.leggi(tracciato(file(""))).isEmpty());
	}

	// ── operazioni valide, nell'ordine del file ─────────────────────────────

	@Test
	void leggeTutteLeOperazioniNellOrdineDelFile() {
		String operazioni = String.join(",",
				"{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\",\"richiesta\":{\"codDocumento\":\"D1\",\"descrizione\":\"x\"},"
						+ "\"personalizzazioneAvviso\":{\"linguaSecondaria\":\"en\",\"causaleTradotta\":\"y\"}}",
				"{\"id\":\"2\",\"tipo\":\"PATCH_POSIZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\","
						+ "\"patch\":[{\"op\":\"replace\",\"path\":\"/descrizione\",\"value\":\"z\"}]}",
				"{\"id\":\"3\",\"tipo\":\"ADD_DEBITORE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"richiesta\":{}}",
				"{\"id\":\"4\",\"tipo\":\"PATCH_DEBITORE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
						+ "\"patch\":[{\"op\":\"replace\",\"path\":\"/soggetto/email\",\"value\":\"a@b.it\"}]}",
				"{\"id\":\"5\",\"tipo\":\"DEL_DEBITORE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\"}",
				"{\"id\":\"6\",\"tipo\":\"ADD_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"richiesta\":[{}]}",
				"{\"id\":\"7\",\"tipo\":\"ANNULLA_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
						+ "\"tipologia\":\"PIANO_RATEALE\"}",
				"{\"id\":\"8\",\"tipo\":\"RIPR_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\","
						+ "\"idOpzionePagamento\":\"8c2f1c52-0000-4000-8000-000000000001\"}",
				"{\"id\":\"9\",\"tipo\":\"SEND_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
						+ "\"tipologia\":\"SOLUZIONE_UNICA\",\"patch\":[{\"op\":\"replace\",\"path\":\"/sendAbilitato\",\"value\":true}]}",
				"{\"id\":\"10\",\"tipo\":\"ADD_PENDENZA\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
						+ "\"tipologia\":\"PIANO_RATEALE\",\"richiesta\":{\"idPendenza\":\"P1\"}}",
				"{\"id\":\"11\",\"tipo\":\"PUT_PENDENZA\",\"idA2A\":\"A\",\"idPendenza\":\"P1\",\"richiesta\":{}}",
				"{\"id\":\"12\",\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"P1\"}",
				"{\"id\":\"13\",\"tipo\":\"RIPR_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"P1\"}");

		List<OperazioneTracciatoV3> lette = this.reader.leggi(tracciato(file(operazioni)));

		assertEquals(13, lette.size());
		for (int i = 0; i < lette.size(); i++) {
			OperazioneTracciatoV3 operazione = lette.get(i);
			assertNull(operazione.getErrore(), "operazione " + (i + 1));
			assertEquals(i + 1L, operazione.getLinea());
			assertEquals(String.valueOf(i + 1), operazione.getId());
		}
		assertEquals(TipoOperazione.ADD_POSIZIONE, lette.get(0).getTipo());
		assertEquals(TipoOperazione.RIPR_PEND, lette.get(12).getTipo());
	}

	@Test
	void addPosizioneRicavaCodDocumentoEImpostaIlDominio() {
		OperazioneTracciatoV3 operazione = una(
				"{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\",\"richiesta\":{\"codDocumento\":\"D1\"}}");

		assertNull(operazione.getErrore());
		assertEquals("D1", operazione.getCodDocumento());
		assertEquals("12345678901", operazione.getRichiesta().path("idDominio").asString());
		assertTrue(operazione.getJsonRichiesta().contains("\"id\":\"1\""));
		assertTrue(!operazione.getJsonRichiesta().contains("idDominio"),
				"la richiesta conservata è quella del file");
	}

	@Test
	void addPosizioneConDominioUgualeEAmmessa() {
		OperazioneTracciatoV3 operazione = una("{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\","
				+ "\"richiesta\":{\"codDocumento\":\"D1\",\"idDominio\":\"12345678901\"}}");
		assertNull(operazione.getErrore());
	}

	@Test
	void importiDecimaliNonPerdonoPrecisione() {
		OperazioneTracciatoV3 operazione = una("{\"id\":\"1\",\"tipo\":\"ADD_PENDENZA\",\"idA2A\":\"A\","
				+ "\"codDocumento\":\"D1\",\"idOpzionePagamento\":\"u\",\"richiesta\":{\"importo\":12345678901234567.89}}");
		assertEquals(0, new java.math.BigDecimal("12345678901234567.89")
				.compareTo(operazione.getRichiesta().path("importo").decimalValue()));
	}

	// ── scarti ──────────────────────────────────────────────────────────────

	@ParameterizedTest
	@MethodSource("scarti")
	void operazioneNonValidaEScartataConIlMotivo(String operazione, String motivo) {
		OperazioneTracciatoV3 lettura = una(operazione);
		assertTrue(lettura.getErrore() != null && lettura.getErrore().contains(motivo),
				"errore: " + lettura.getErrore());
	}

	static Stream<Arguments> scarti() {
		return Stream.of(
				Arguments.of("{\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"P\"}", "id obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"idA2A\":\"A\",\"idPendenza\":\"P\"}", "tipo obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ANNULLA_PEND\",\"idPendenza\":\"P\"}", "idA2A obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD\",\"idA2A\":\"A\"}", "Tipo di operazione non supportato: ADD"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"DEL\",\"idA2A\":\"A\"}", "Tipo di operazione non supportato: DEL"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"INESISTENTE\",\"idA2A\":\"A\"}", "Tipo di operazione non supportato: INESISTENTE"),
				Arguments.of("{\"id\":1,\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"P\"}", "Il campo 'id' non è una stringa"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\"}", "idPendenza obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\"}", "richiesta obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\",\"richiesta\":{}}", "richiesta.codDocumento obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\",\"richiesta\":[]}", "Il campo 'richiesta' non è un oggetto"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\",\"richiesta\":{\"codDocumento\":\"D\",\"idDominio\":\"99999999999\"}}", "diverso da quello del file"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"PATCH_POSIZIONE\",\"idA2A\":\"A\",\"patch\":[{}]}", "codDocumento obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"PATCH_POSIZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\"}", "patch obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"PATCH_POSIZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"patch\":[]}", "deve essere un elenco non vuoto"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"PATCH_POSIZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"patch\":[1]}", "devono essere oggetti"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"DEL_DEBITORE\",\"idA2A\":\"A\",\"codDocumento\":\"D\"}", "debitore obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\"}", "richiesta obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"richiesta\":{}}", "deve essere un elenco non vuoto"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"richiesta\":[1]}", "devono essere oggetti"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"debitore\":\"X\",\"richiesta\":[{}]}", "non è ammesso per ADD_OPZIONE"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ANNULLA_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"debitore\":\"X\"}", "opzione di pagamento non indicata"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ANNULLA_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"tipologia\":\"PIANO_RATEALE\"}", "opzione di pagamento non indicata"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ANNULLA_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"debitore\":\"X\",\"tipologia\":\"ALTRO\"}", "tipologia non valida: ALTRO"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"RIPR_OPZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"debitore\":\"X\",\"tipologia\":\"PIANO_RATEALE\"}", "idOpzionePagamento obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_PENDENZA\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"idOpzionePagamento\":\"u\"}", "richiesta obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"PUT_PENDENZA\",\"idA2A\":\"A\",\"idPendenza\":\"P\"}", "richiesta obbligatorio"),
				Arguments.of("{\"id\":\"1\",\"tipo\":\"ADD_DEBITORE\",\"idA2A\":\"A\",\"codDocumento\":\"D\",\"richiesta\":{},\"personalizzazioneAvviso\":{}}", "personalizzazioneAvviso non è ammessa per ADD_DEBITORE"));
	}

	@Test
	void operazioneNonOggettoEScartata() {
		List<OperazioneTracciatoV3> lette = this.reader.leggi(tracciato(file("\"x\",1")));
		assertEquals(2, lette.size());
		assertEquals("L'operazione non è un oggetto JSON", lette.get(0).getErrore());
		assertEquals("L'operazione non è un oggetto JSON", lette.get(1).getErrore());
	}

	@Test
	void idDuplicatoScartaSoloLeOccorrenzeSuccessive() {
		String operazioni = "{\"id\":\"1\",\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"P\"},"
				+ "{\"id\":\"1\",\"tipo\":\"RIPR_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"P\"},"
				+ "{\"id\":\"2\",\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"Q\"}";
		List<OperazioneTracciatoV3> lette = this.reader.leggi(tracciato(file(operazioni)));

		assertNull(lette.get(0).getErrore());
		assertEquals("id duplicato: 1", lette.get(1).getErrore());
		assertNull(lette.get(2).getErrore());
	}

	@Test
	void unaOperazioneScartataNonFermaLeAltre() {
		String operazioni = "{\"id\":\"1\",\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\"},"
				+ "{\"id\":\"2\",\"tipo\":\"ANNULLA_PEND\",\"idA2A\":\"A\",\"idPendenza\":\"P\"}";
		List<OperazioneTracciatoV3> lette = this.reader.leggi(tracciato(file(operazioni)));

		assertTrue(!lette.get(0).isValida());
		assertTrue(lette.get(1).isValida());
	}
}
