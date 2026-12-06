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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.entity.Tracciato;
import tools.jackson.databind.json.JsonMapper;

class DipendenzeV3Test {

	private static final String POSIZIONE = "{\"id\":\"1\",\"tipo\":\"ADD_POSIZIONE\",\"idA2A\":\"A\",\"richiesta\":"
			+ "{\"codDocumento\":\"D1\",\"debitori\":[{\"soggetto\":{\"identificativo\":\"rss\"},\"opzioniPagamento\":"
			+ "[{\"tipologia\":\"PIANO_RATEALE\",\"pendenze\":[{\"idPendenza\":\"P1\"},{\"idPendenza\":\"P2\"}]}]}]}}";

	private static List<OperazioneTracciatoV3> operazioni(String... operazioni) {
		String json = "{\"versione\":3,\"idDominio\":\"12345678901\",\"operazioni\":[" + String.join(",", operazioni)
				+ "]}";
		return new TracciatoV3Reader(JsonMapper.builder().build())
				.leggi(Tracciato.builder().codDominio("12345678901").rawRichiesta(json.getBytes(StandardCharsets.UTF_8))
						.build());
	}

	private static String op(String id, String tipo, String campi) {
		return "{\"id\":\"" + id + "\",\"tipo\":\"" + tipo + "\",\"idA2A\":\"A\"" + (campi.isEmpty() ? "" : "," + campi)
				+ "}";
	}

	// ── dipendenze ──────────────────────────────────────────────────────────

	@Test
	void leOperazioniSuCioCheLaCreazioneDellaPosizioneCreaDipendonoDaEssa() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(POSIZIONE,
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"),
				op("3", "ADD_DEBITORE", "\"codDocumento\":\"D1\",\"richiesta\":{}"),
				op("4", "PATCH_DEBITORE", "\"codDocumento\":\"D1\",\"debitore\":\"RSS\",\"patch\":[{}]"),
				op("5", "DEL_DEBITORE", "\"codDocumento\":\"D1\",\"debitore\":\"Rss\""),
				op("6", "ADD_OPZIONE", "\"codDocumento\":\"D1\",\"richiesta\":[{\"identificativoDebitore\":\"RSS\","
						+ "\"opzionePagamento\":{}}]"),
				op("7", "ANNULLA_OPZIONE",
						"\"codDocumento\":\"D1\",\"debitore\":\"RSS\",\"tipologia\":\"PIANO_RATEALE\""),
				op("8", "ADD_PENDENZA", "\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
						+ "\"tipologia\":\"PIANO_RATEALE\",\"richiesta\":{}"),
				op("9", "PUT_PENDENZA", "\"idPendenza\":\"P1\",\"richiesta\":{}"),
				op("10", "ANNULLA_PEND", "\"idPendenza\":\"P2\""),
				op("11", "RIPR_PEND", "\"idPendenza\":\"P2\"")));

		for (long linea = 2; linea <= 11; linea++) {
			assertEquals(List.of(1L), dipendenze.get(linea), "linea " + linea);
		}
		assertFalse(dipendenze.containsKey(1L));
	}

	@Test
	void ilDebitoreSiConfrontaSenzaDistinguereMaiuscole() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(POSIZIONE,
				op("2", "DEL_DEBITORE", "\"codDocumento\":\"D1\",\"debitore\":\"RsS\"")));
		assertEquals(List.of(1L), dipendenze.get(2L));
	}

	@Test
	void unOpzioneIndicataPerIdentificativoDipendeDallaPosizione() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(POSIZIONE,
				op("2", "RIPR_OPZIONE", "\"codDocumento\":\"D1\",\"idOpzionePagamento\":\"u\""),
				op("3", "ANNULLA_OPZIONE", "\"codDocumento\":\"D1\",\"idOpzionePagamento\":\"u\"")));
		assertEquals(List.of(1L), dipendenze.get(2L));
		assertEquals(List.of(1L), dipendenze.get(3L));
	}

	@Test
	void dipendeDallUltimaOperazioneCheCreaCioCheCerca() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(POSIZIONE,
				op("2", "ANNULLA_OPZIONE",
						"\"codDocumento\":\"D1\",\"debitore\":\"RSS\",\"tipologia\":\"PIANO_RATEALE\""),
				op("3", "ADD_OPZIONE", "\"codDocumento\":\"D1\",\"richiesta\":[{\"identificativoDebitore\":\"RSS\","
						+ "\"opzionePagamento\":{\"tipologia\":\"PIANO_RATEALE\",\"pendenze\":[{\"idPendenza\":\"P9\"}]}}]"),
				op("4", "ADD_PENDENZA", "\"codDocumento\":\"D1\",\"debitore\":\"RSS\","
						+ "\"tipologia\":\"PIANO_RATEALE\",\"richiesta\":{}"),
				op("5", "ANNULLA_PEND", "\"idPendenza\":\"P9\"")));

		assertEquals(List.of(1L), dipendenze.get(2L));
		assertEquals(List.of(1L), dipendenze.get(3L), "le opzioni si aggiungono a una posizione creata nel file");
		assertEquals(List.of(3L), dipendenze.get(4L), "la nuova opzione, non quella annullata");
		assertEquals(List.of(3L), dipendenze.get(5L));
	}

	@Test
	void unaPendenzaCreataDaAddPendenzaEDaCuiDipendeChiLaModifica() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(
				op("1", "ADD_PENDENZA", "\"codDocumento\":\"D1\",\"idOpzionePagamento\":\"u\","
						+ "\"richiesta\":{\"idPendenza\":\"P5\"}"),
				op("2", "PUT_PENDENZA", "\"idPendenza\":\"P5\",\"richiesta\":{}")));
		assertEquals(List.of(1L), dipendenze.get(2L));
	}

	@Test
	void cioCheNonECreatoNelFileNonHaDipendenze() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(
				op("1", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"),
				op("2", "ANNULLA_OPZIONE", "\"codDocumento\":\"D1\",\"debitore\":\"X\",\"tipologia\":\"PIANO_RATEALE\""),
				op("3", "ANNULLA_PEND", "\"idPendenza\":\"P1\"")));
		assertTrue(dipendenze.isEmpty());
	}

	@Test
	void unaPosizioneDiversaNonCreaDipendenze() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(POSIZIONE,
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D2\",\"patch\":[{}]")));
		assertTrue(dipendenze.isEmpty());
	}

	@Test
	void ilCreatoreScartatoResta() {
		List<OperazioneTracciatoV3> operazioni = operazioni(
				op("1", "ADD_POSIZIONE", "\"richiesta\":{\"codDocumento\":\"D1\"},\"personalizzazioneAvviso\":3"),
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"));
		assertFalse(operazioni.get(0).isValida());
		assertEquals(List.of(1L), DipendenzeV3.dipendenze(operazioni).get(2L),
				"chi dipende da una creazione scartata non e' eseguito");
	}

	@Test
	void operazioniNonValideSenzaTipoNonFannoErrori() {
		List<OperazioneTracciatoV3> operazioni = operazioni("\"x\"", "{}", op("1", "ANNULLA_PEND", "\"idPendenza\":\"P\""));
		assertTrue(DipendenzeV3.dipendenze(operazioni).isEmpty());
		assertEquals(3, DipendenzeV3.sequenze(operazioni).size());
	}

	// ── sequenze ────────────────────────────────────────────────────────────

	@Test
	void leOperazioniDiUnaPosizioneSonoInUnaSequenzaNellOrdineDelFile() {
		List<List<OperazioneTracciatoV3>> sequenze = DipendenzeV3.sequenze(operazioni(POSIZIONE,
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D2\",\"patch\":[{}]"),
				op("3", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"),
				op("4", "PUT_PENDENZA", "\"idPendenza\":\"P1\",\"richiesta\":{}")));

		assertEquals(2, sequenze.size());
		assertEquals(List.of("1", "3", "4"), sequenze.get(0).stream().map(OperazioneTracciatoV3::getId).toList());
		assertEquals(List.of("2"), sequenze.get(1).stream().map(OperazioneTracciatoV3::getId).toList());
	}

	@Test
	void unaPendenzaEsistenteNonLegataAUnaPosizioneDelFileHaLaSuaSequenza() {
		List<List<OperazioneTracciatoV3>> sequenze = DipendenzeV3.sequenze(operazioni(
				op("1", "ANNULLA_PEND", "\"idPendenza\":\"P1\""),
				op("2", "RIPR_PEND", "\"idPendenza\":\"P1\""),
				op("3", "ANNULLA_PEND", "\"idPendenza\":\"P2\"")));

		assertEquals(2, sequenze.size());
		assertEquals(List.of("1", "2"), sequenze.get(0).stream().map(OperazioneTracciatoV3::getId).toList());
	}

	@Test
	void ognunaDelleDuePosizioniHaLaPropriaSequenza() {
		List<List<OperazioneTracciatoV3>> sequenze = DipendenzeV3.sequenze(operazioni(
				op("1", "PATCH_POSIZIONE", "\"codDocumento\":\"D1\",\"patch\":[{}]"),
				op("2", "PATCH_POSIZIONE", "\"codDocumento\":\"D2\",\"patch\":[{}]"),
				op("3", "DEL_DEBITORE", "\"codDocumento\":\"D1\",\"debitore\":\"X\"")));
		assertEquals(2, sequenze.size());
	}

	@Test
	void applicazioniDiverseConLoStessoCodiceDocumentoSonoPosizioniDiverse() {
		List<List<OperazioneTracciatoV3>> sequenze = DipendenzeV3.sequenze(operazioni(
				"{\"id\":\"1\",\"tipo\":\"PATCH_POSIZIONE\",\"idA2A\":\"A\",\"codDocumento\":\"D1\",\"patch\":[{}]}",
				"{\"id\":\"2\",\"tipo\":\"PATCH_POSIZIONE\",\"idA2A\":\"B\",\"codDocumento\":\"D1\",\"patch\":[{}]}"));
		assertEquals(2, sequenze.size());
	}

	// ── pendenze esistenti ──────────────────────────────────────────────────

	@Test
	void unaPendenzaNonCreataNelFileEEsistente() {
		assertEquals(java.util.Set.of(List.of("A", "X9")), DipendenzeV3.pendenzeEsistenti(operazioni(POSIZIONE,
				op("2", "ANNULLA_PEND", "\"idPendenza\":\"P1\""), op("3", "RIPR_PEND", "\"idPendenza\":\"X9\""))));
	}

	@Test
	void unaPendenzaEsistenteSegueLaSequenzaDellaSuaPosizione() {
		List<OperazioneTracciatoV3> operazioni = operazioni(
				op("1", "PATCH_POSIZIONE", "\"codDocumento\":\"D5\",\"patch\":[{}]"),
				op("2", "ANNULLA_PEND", "\"idPendenza\":\"X9\""),
				op("3", "RIPR_PEND", "\"idPendenza\":\"Y1\""));

		List<List<OperazioneTracciatoV3>> sequenze = DipendenzeV3.sequenze(operazioni,
				Map.of(List.of("A", "X9"), "D5"));

		assertEquals(2, sequenze.size());
		assertEquals(List.of("1", "2"), sequenze.get(0).stream().map(OperazioneTracciatoV3::getId).toList());
		assertEquals(List.of("3"), sequenze.get(1).stream().map(OperazioneTracciatoV3::getId).toList());
	}

	@Test
	void duePendenzeEsistentiDellaStessaPosizioneSonoInSequenza() {
		List<List<OperazioneTracciatoV3>> sequenze = DipendenzeV3.sequenze(
				operazioni(op("1", "ANNULLA_PEND", "\"idPendenza\":\"X1\""),
						op("2", "RIPR_PEND", "\"idPendenza\":\"X2\"")),
				Map.of(List.of("A", "X1"), "D5", List.of("A", "X2"), "D5"));

		assertEquals(1, sequenze.size());
	}

	@Test
	void leOperazioniIncompleteNonImpedisconoLaRicercaDellePendenzeEsistenti() {
		List<OperazioneTracciatoV3> operazioni = operazioni(
				op("1", "PUT_PENDENZA", "\"richiesta\":{}"),
				op("2", "ANNULLA_PEND", "\"idPendenza\":\"X9\""),
				"{\"id\":\"3\",\"tipo\":\"RIPR_PEND\",\"idPendenza\":\"X8\"}");

		assertEquals(java.util.Set.of(List.of("A", "X9")), DipendenzeV3.pendenzeEsistenti(operazioni));
		assertEquals(3, DipendenzeV3.sequenze(operazioni, Map.of(List.of("A", "X9"), "D5")).size());
	}

	@Test
	void lAggiuntaDelleOpzioniDipendeDallaPosizioneEDaOgniDebitoreIndicato() {
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni(POSIZIONE,
				op("2", "ADD_DEBITORE", "\"codDocumento\":\"D1\",\"richiesta\":{\"soggetto\":"
						+ "{\"identificativo\":\"BNC\"},\"opzioniPagamento\":[]}"),
				op("3", "ADD_OPZIONE", "\"codDocumento\":\"D1\",\"richiesta\":["
						+ "{\"identificativoDebitore\":\"rss\",\"opzionePagamento\":{}},"
						+ "{\"identificativoDebitore\":\"BNC\",\"opzionePagamento\":{}}]")));

		assertEquals(List.of(1L, 2L), dipendenze.get(3L));
	}
}
