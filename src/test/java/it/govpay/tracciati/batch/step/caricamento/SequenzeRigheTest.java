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

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import it.govpay.tracciati.batch.dto.AnnullamentoPendenza;
import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import tools.jackson.databind.json.JsonMapper;

class SequenzeRigheTest {

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	void righeDelloStessoDocumentoOPendenzaFormanoUnaSequenzaOrdinata() {
		List<RigaTracciato> righe = List.of(
				riga(1, "A", "P1", "DOC"),
				riga(2, "A", "P2", null),
				riga(3, "A", "P3", "DOC"),
				riga(4, "A", "P3", "DOC2"),
				riga(5, "A", "P4", "DOC2"),
				riga(6, "B", "P1", "DOC"),
				riga(7, "A", "P2", null));

		List<List<Long>> sequenze = SequenzeRighe.di(righe, Map.of()).stream()
				.map(s -> s.stream().map(RigaTracciato::getLinea).toList())
				.toList();

		assertEquals(List.of(List.of(1L, 3L, 4L, 5L), List.of(2L, 7L), List.of(6L)), sequenze);
	}

	@Test
	void unaRigaCheUnisceDueSequenzeLeFonde() {
		List<RigaTracciato> righe = List.of(
				riga(1, "A", "P1", "X"),
				riga(2, "A", "P2", "Y"),
				riga(3, "A", "P1", "Y"));

		assertEquals(1, SequenzeRighe.di(righe, Map.of()).size());
	}

	@Test
	void ilDocumentoDellaPosizioneGiaPresenteUnisceLeRighe() {
		AnnullamentoPendenza annullamento = new AnnullamentoPendenza();
		annullamento.setIdA2A("A");
		annullamento.setIdPendenza("P3");
		RigaTracciato annulla = new RigaTracciato();
		annulla.setLinea(4L);
		annulla.setTipoOperazione(TipoOperazione.DEL);
		annulla.setAnnullamento(annullamento);
		List<RigaTracciato> righe = List.of(
				riga(1, "A", "P1", null),
				riga(2, "A", "P2", null),
				riga(3, "A", "NUOVA", "DOC"),
				annulla,
				riga(5, "B", "P1", null));

		List<List<Long>> sequenze = SequenzeRighe.di(righe, Map.of(
				new ChiavePendenza("A", "P1"), "DOC",
				new ChiavePendenza("A", "P2"), "DOC",
				new ChiavePendenza("A", "P3"), "DOC")).stream()
				.map(s -> s.stream().map(RigaTracciato::getLinea).toList())
				.toList();

		assertEquals(List.of(List.of(1L, 2L, 3L, 4L), List.of(5L)), sequenze);
	}

	private RigaTracciato riga(long linea, String idA2A, String idPendenza, String documento) {
		var pendenza = this.mapper.createObjectNode().put("idA2A", idA2A).put("idPendenza", idPendenza);
		if (documento != null) {
			pendenza.putObject("documento").put("identificativo", documento);
		}
		RigaTracciato riga = new RigaTracciato();
		riga.setLinea(linea);
		riga.setTipoOperazione(TipoOperazione.ADD);
		riga.setPendenza(pendenza);
		return riga;
	}
}
