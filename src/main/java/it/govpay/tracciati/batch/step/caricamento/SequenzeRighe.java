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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import it.govpay.tracciati.batch.dto.RigaTracciato;
import tools.jackson.databind.node.ObjectNode;

/**
 * Raggruppa le righe che vanno eseguite una dopo l'altra: quelle della stessa pendenza
 * ({@code idA2A}, {@code idPendenza}) e quelle dello stesso documento ({@code idA2A},
 * {@code documento.identificativo}), anche indirettamente. Ogni sequenza mantiene l'ordine del
 * file; sequenze diverse sono indipendenti.
 */
final class SequenzeRighe {

	private SequenzeRighe() {
	}

	static List<List<RigaTracciato>> di(List<RigaTracciato> righe) {
		int[] radici = new int[righe.size()];
		Map<List<String>, Integer> primaRiga = new HashMap<>();
		for (int i = 0; i < righe.size(); i++) {
			radici[i] = i;
			for (List<String> chiave : chiavi(righe.get(i))) {
				Integer altra = primaRiga.putIfAbsent(chiave, i);
				if (altra != null) {
					radici[radice(radici, i)] = radice(radici, altra);
				}
			}
		}
		Map<Integer, List<RigaTracciato>> sequenze = new LinkedHashMap<>();
		for (int i = 0; i < righe.size(); i++) {
			sequenze.computeIfAbsent(radice(radici, i), k -> new ArrayList<>()).add(righe.get(i));
		}
		return List.copyOf(sequenze.values());
	}

	private static int radice(int[] radici, int i) {
		while (radici[i] != i) {
			radici[i] = radici[radici[i]];
			i = radici[i];
		}
		return i;
	}

	private static List<List<String>> chiavi(RigaTracciato riga) {
		List<List<String>> chiavi = new ArrayList<>();
		ObjectNode pendenza = riga.getPendenza();
		if (pendenza != null) {
			String idA2A = pendenza.path("idA2A").asString("");
			chiavi.add(List.of("P", idA2A, pendenza.path("idPendenza").asString("")));
			String documento = pendenza.path("documento").path("identificativo").asString("");
			if (!documento.isEmpty()) {
				chiavi.add(List.of("D", idA2A, documento));
			}
		} else if (riga.getAnnullamento() != null) {
			chiavi.add(List.of("P", String.valueOf(riga.getAnnullamento().getIdA2A()),
					String.valueOf(riga.getAnnullamento().getIdPendenza())));
		}
		return chiavi;
	}
}
