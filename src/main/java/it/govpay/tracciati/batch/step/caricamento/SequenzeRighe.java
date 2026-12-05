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

/**
 * Raggruppa le righe che vanno eseguite una dopo l'altra: quelle della stessa pendenza
 * ({@code idA2A}, {@code idPendenza}) e quelle dello stesso documento, anche indirettamente. Il
 * documento di una riga e' quello indicato in {@code documento.identificativo} e quello della
 * posizione debitoria in cui la pendenza e' gia' presente. Ogni sequenza mantiene l'ordine del
 * file; sequenze diverse sono indipendenti.
 */
final class SequenzeRighe {

	private SequenzeRighe() {
	}

	static List<List<RigaTracciato>> di(List<RigaTracciato> righe,
			Map<ChiavePendenza, String> documentiSalvati) {
		int[] radici = new int[righe.size()];
		Map<List<String>, Integer> primaRiga = new HashMap<>();
		for (int i = 0; i < righe.size(); i++) {
			radici[i] = i;
			for (List<String> chiave : chiavi(righe.get(i), documentiSalvati)) {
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

	private static List<List<String>> chiavi(RigaTracciato riga, Map<ChiavePendenza, String> documentiSalvati) {
		List<List<String>> chiavi = new ArrayList<>();
		if (riga.getPendenza() == null && riga.getAnnullamento() == null) {
			return chiavi;
		}
		ChiavePendenza chiave = ChiavePendenza.di(riga);
		chiavi.add(List.of("P", chiave.idA2A(), chiave.idPendenza()));
		if (riga.getPendenza() != null) {
			String documento = riga.getPendenza().path("documento").path("identificativo").asString("");
			if (!documento.isEmpty()) {
				chiavi.add(List.of("D", chiave.idA2A(), documento));
			}
		}
		String salvato = documentiSalvati.get(chiave);
		if (salvato != null) {
			chiavi.add(List.of("D", chiave.idA2A(), salvato));
		}
		return chiavi;
	}
}
