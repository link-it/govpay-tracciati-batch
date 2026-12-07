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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import tools.jackson.databind.JsonNode;

/**
 * Dipendenze tra le operazioni di un tracciato v3, ricavate dai riferimenti: un'operazione
 * dipende dall'ultima operazione precedente che crea cio' a cui si riferisce (la posizione, un
 * debitore, un'opzione di debitore e tipologia, una pendenza). Un'operazione che ne crea piu' d'una
 * insieme, come la creazione di una posizione, e' il creatore di tutte.
 *
 * <p>Le operazioni sulla stessa posizione, o sulla stessa pendenza creata nel file, formano una
 * sequenza da eseguire nell'ordine del file; sequenze diverse sono indipendenti.</p>
 */
final class DipendenzeV3 {

	private DipendenzeV3() {
	}

	/** Linea di ogni operazione, con le linee delle operazioni da cui dipende. */
	static Map<Long, List<Long>> dipendenze(List<OperazioneTracciatoV3> operazioni) {
		Map<String, Long> creatori = new HashMap<>();
		Map<Long, List<Long>> dipendenze = new LinkedHashMap<>();
		for (OperazioneTracciatoV3 operazione : operazioni) {
			List<Long> da = new ArrayList<>();
			for (String chiave : richiesti(operazione)) {
				Long creatore = creatori.get(chiave);
				if (creatore != null && !da.contains(creatore)) {
					da.add(creatore);
				}
			}
			if (!da.isEmpty()) {
				dipendenze.put(operazione.getLinea(), da);
			}
			for (String chiave : creati(operazione)) {
				creatori.put(chiave, operazione.getLinea());
			}
		}
		return dipendenze;
	}

	/**
	 * Pendenze, come {@code [idA2A, idPendenza]}, a cui si riferiscono operazioni senza che il file
	 * le abbia create prima: la loro posizione si conosce solo leggendola.
	 */
	static Set<List<String>> pendenzeEsistenti(List<OperazioneTracciatoV3> operazioni) {
		Set<String> create = new LinkedHashSet<>();
		Set<List<String>> esistenti = new LinkedHashSet<>();
		for (OperazioneTracciatoV3 operazione : operazioni) {
			if (operazione.isValida()) {
				for (String chiave : richiesti(operazione)) {
					if (chiave.startsWith("T|") && !create.contains(chiave)) {
						esistenti.add(List.of(operazione.getIdA2A(), operazione.getIdPendenza()));
					}
				}
			}
			create.addAll(creati(operazione));
		}
		return esistenti;
	}

	/** Come {@link #sequenze(List, Map)}, senza posizioni note per le pendenze esistenti. */
	static List<List<OperazioneTracciatoV3>> sequenze(List<OperazioneTracciatoV3> operazioni) {
		return sequenze(operazioni, Map.of());
	}

	/**
	 * Gruppi di operazioni da eseguire in ordine, nell'ordine di comparsa nel file. Le operazioni su
	 * una pendenza esistente sono nella sequenza della sua posizione, il cui codice documento e' in
	 * {@code posizioniDelleEsistenti} (chiave {@code [idA2A, idPendenza]}).
	 */
	static List<List<OperazioneTracciatoV3>> sequenze(List<OperazioneTracciatoV3> operazioni,
			Map<List<String>, String> posizioniDelleEsistenti) {
		int[] radici = new int[operazioni.size()];
		Map<String, Integer> prima = new HashMap<>();
		for (int i = 0; i < operazioni.size(); i++) {
			radici[i] = i;
			for (String chiave : chiaviSequenza(operazioni.get(i), posizioniDelleEsistenti)) {
				Integer altra = prima.putIfAbsent(chiave, i);
				if (altra != null) {
					radici[radice(radici, i)] = radice(radici, altra);
				}
			}
		}
		Map<Integer, List<OperazioneTracciatoV3>> sequenze = new LinkedHashMap<>();
		for (int i = 0; i < operazioni.size(); i++) {
			sequenze.computeIfAbsent(radice(radici, i), k -> new ArrayList<>()).add(operazioni.get(i));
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

	/** La posizione e le pendenze create o indicate: due operazioni che ne condividono una sono in sequenza. */
	private static Set<String> chiaviSequenza(OperazioneTracciatoV3 op, Map<List<String>, String> posizioni) {
		Set<String> chiavi = new LinkedHashSet<>();
		if (op.getCodDocumento() != null) {
			chiavi.add(posizione(op));
		} else if (op.isValida() && op.getIdPendenza() != null) {
			String codDocumento = posizioni.get(List.of(op.getIdA2A(), op.getIdPendenza()));
			if (codDocumento != null) {
				chiavi.add("P|" + op.getIdA2A() + "|" + codDocumento);
			}
		}
		for (String chiave : creati(op)) {
			if (chiave.startsWith("T|")) {
				chiavi.add(chiave);
			}
		}
		for (String chiave : richiesti(op)) {
			if (chiave.startsWith("T|")) {
				chiavi.add(chiave);
			}
		}
		return chiavi;
	}

	private static Set<String> creati(OperazioneTracciatoV3 op) {
		Set<String> chiavi = new LinkedHashSet<>();
		JsonNode richiesta = op.getRichiesta();
		if (op.getTipo() == null || (richiesta == null && op.getOpzioni() == null)) {
			return chiavi;
		}
		switch (op.getTipo()) {
		case ADD_POSIZIONE -> {
			chiavi.add(posizione(op));
			for (JsonNode debitore : richiesta.path("debitori")) {
				creatiDaDebitore(op, debitore, chiavi);
			}
		}
		case ADD_DEBITORE -> creatiDaDebitore(op, richiesta, chiavi);
		case ADD_OPZIONE -> {
			for (JsonNode voce : op.getOpzioni()) {
				creatiDaOpzione(op, voce.path("identificativoDebitore").asString(""), voce.path("opzionePagamento"),
						chiavi);
			}
		}
		case ADD_PENDENZA -> chiavi.add(pendenza(op, richiesta.path("idPendenza").asString("")));
		default -> {
			// le altre operazioni non creano nulla
		}
		}
		return chiavi;
	}

	private static void creatiDaDebitore(OperazioneTracciatoV3 op, JsonNode debitore, Set<String> chiavi) {
		String identificativo = debitore.path("soggetto").path("identificativo").asString("");
		chiavi.add(debitore(op, identificativo));
		for (JsonNode opzione : debitore.path("opzioniPagamento")) {
			creatiDaOpzione(op, identificativo, opzione, chiavi);
		}
	}

	private static void creatiDaOpzione(OperazioneTracciatoV3 op, String debitore, JsonNode opzione,
			Set<String> chiavi) {
		chiavi.add(opzione(op, debitore, opzione.path("tipologia").asString("")));
		for (JsonNode pendenza : opzione.path("pendenze")) {
			chiavi.add(pendenza(op, pendenza.path("idPendenza").asString("")));
		}
	}

	private static Set<String> richiesti(OperazioneTracciatoV3 op) {
		Set<String> chiavi = new LinkedHashSet<>();
		if (op.getTipo() == null) {
			return chiavi;
		}
		switch (op.getTipo()) {
		case PATCH_POSIZIONE, ADD_DEBITORE, RIPR_OPZIONE -> chiavi.add(posizione(op));
		case ADD_OPZIONE -> {
			chiavi.add(posizione(op));
			if (op.getOpzioni() != null) {
				for (JsonNode voce : op.getOpzioni()) {
					chiavi.add(debitore(op, voce.path("identificativoDebitore").asString("")));
				}
			}
		}
		case PATCH_DEBITORE, DEL_DEBITORE -> chiavi.add(debitore(op, op.getDebitore()));
		case ANNULLA_OPZIONE, SEND_OPZIONE, ADD_PENDENZA -> chiavi
				.add(op.getIdOpzionePagamento() != null ? posizione(op)
						: opzione(op, op.getDebitore(), op.getTipologia()));
		case PUT_PENDENZA, ANNULLA_PEND, RIPR_PEND -> chiavi.add(pendenza(op, op.getIdPendenza()));
		default -> {
			// ADD_POSIZIONE non si riferisce a nulla
		}
		}
		return chiavi;
	}

	private static String posizione(OperazioneTracciatoV3 op) {
		return "P|" + op.getIdA2A() + "|" + op.getCodDocumento();
	}

	private static String debitore(OperazioneTracciatoV3 op, String identificativo) {
		return "D|" + op.getIdA2A() + "|" + op.getCodDocumento() + "|" + maiuscolo(identificativo);
	}

	private static String opzione(OperazioneTracciatoV3 op, String debitore, String tipologia) {
		return "O|" + op.getIdA2A() + "|" + op.getCodDocumento() + "|" + maiuscolo(debitore) + "|" + tipologia;
	}

	private static String pendenza(OperazioneTracciatoV3 op, String idPendenza) {
		return "T|" + op.getIdA2A() + "|" + idPendenza;
	}

	private static String maiuscolo(String valore) {
		return String.valueOf(valore).toUpperCase(Locale.ROOT);
	}
}
