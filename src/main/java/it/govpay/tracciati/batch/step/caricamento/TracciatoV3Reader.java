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
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Legge un tracciato v3: {@code versione}, {@code idDominio} e l'elenco {@code operazioni}, in
 * ordine di file.
 *
 * <p>Un file non v3, con un dominio diverso da quello del tracciato o senza l'elenco delle
 * operazioni è rifiutato per intero. Un'operazione non valida è scartata con il motivo e le altre
 * proseguono: sono scartate le operazioni senza {@code id}, con un {@code id} già usato da una
 * operazione precedente, di tipo sconosciuto, senza i riferimenti o il corpo del loro tipo, e con
 * un {@code idDominio} della richiesta diverso da quello del file. La validazione del contenuto
 * del corpo è di pendenze-api.</p>
 */
public class TracciatoV3Reader {

	private static final Set<TipoOperazione> TIPI = EnumSet.range(TipoOperazione.ADD_POSIZIONE,
			TipoOperazione.RIPR_PEND);

	private static final Set<TipoOperazione> TIPI_CON_PERSONALIZZAZIONE = EnumSet.of(TipoOperazione.ADD_POSIZIONE,
			TipoOperazione.PATCH_POSIZIONE);

	private static final Set<String> TIPOLOGIE = Set.of("PIANO_RATEALE", "SOLUZIONE_UNICA",
			"SOLUZIONE_UNICA_ENTRO", "SOLUZIONE_UNICA_OLTRE", "SOLUZIONE_UNICA_RIDOTTO",
			"SOLUZIONE_UNICA_SCONTATO");

	private final ObjectMapper objectMapper;

	public TracciatoV3Reader(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	/**
	 * @throws IllegalArgumentException se il file non è un tracciato v3 valido nel suo insieme
	 */
	public List<OperazioneTracciatoV3> leggi(Tracciato tracciato) {
		JsonNode contenuto = this.objectMapper.reader()
				.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
				.readTree(tracciato.getRawRichiesta());

		if (VersioneTracciato.di(contenuto) != VersioneTracciato.V3) {
			throw new IllegalArgumentException("Il tracciato non è un tracciato v3");
		}
		String idDominio = contenuto.path("idDominio").isString() ? contenuto.path("idDominio").asString() : null;
		if (idDominio == null || !idDominio.equals(tracciato.getCodDominio())) {
			throw new IllegalArgumentException("L'idDominio del file [" + idDominio
					+ "] è diverso dal dominio del tracciato [" + tracciato.getCodDominio() + "]");
		}
		JsonNode elenco = contenuto.path("operazioni");
		if (!elenco.isArray()) {
			throw new IllegalArgumentException("'operazioni' deve essere un elenco");
		}

		List<OperazioneTracciatoV3> operazioni = new ArrayList<>();
		Set<String> idUsati = new HashSet<>();
		long linea = 0;
		for (JsonNode elemento : elenco) {
			operazioni.add(leggi(++linea, elemento, idDominio, idUsati));
		}
		return operazioni;
	}

	private OperazioneTracciatoV3 leggi(long linea, JsonNode elemento, String idDominio, Set<String> idUsati) {
		OperazioneTracciatoV3 operazione = new OperazioneTracciatoV3();
		operazione.setLinea(linea);
		operazione.setJsonRichiesta(this.objectMapper.writeValueAsString(elemento));
		if (!(elemento instanceof ObjectNode nodo)) {
			operazione.setErrore("L'operazione non è un oggetto JSON");
			return operazione;
		}
		try {
			leggiCampi(operazione, nodo, idDominio, idUsati);
		} catch (IllegalArgumentException e) {
			operazione.setErrore(e.getMessage());
		}
		return operazione;
	}

	private void leggiCampi(OperazioneTracciatoV3 operazione, ObjectNode nodo, String idDominio,
			Set<String> idUsati) {
		operazione.setId(testo(nodo, "id"));
		if (operazione.getId() == null) {
			throw new IllegalArgumentException("id obbligatorio");
		}
		if (!idUsati.add(operazione.getId())) {
			throw new IllegalArgumentException("id duplicato: " + operazione.getId());
		}
		String tipo = testo(nodo, "tipo");
		if (tipo == null) {
			throw new IllegalArgumentException("tipo obbligatorio");
		}
		operazione.setTipo(tipoOperazione(tipo));
		operazione.setIdA2A(testo(nodo, "idA2A"));
		if (operazione.getIdA2A() == null) {
			throw new IllegalArgumentException("idA2A obbligatorio");
		}

		operazione.setCodDocumento(testo(nodo, "codDocumento"));
		operazione.setDebitore(testo(nodo, "debitore"));
		operazione.setTipologia(testo(nodo, "tipologia"));
		operazione.setIdOpzionePagamento(testo(nodo, "idOpzionePagamento"));
		operazione.setIdPendenza(testo(nodo, "idPendenza"));
		if (operazione.getTipo() == TipoOperazione.ADD_OPZIONE) {
			operazione.setOpzioni(elencoDiOggetti(nodo, "richiesta"));
		} else {
			operazione.setRichiesta(oggetto(nodo, "richiesta"));
		}
		if (operazione.getTipo() == TipoOperazione.ADD_POSIZIONE && operazione.getRichiesta() != null) {
			operazione.setCodDocumento(testo(operazione.getRichiesta(), "codDocumento"));
		}
		operazione.setPatch(patch(nodo));
		operazione.setPersonalizzazioneAvviso(oggetto(nodo, "personalizzazioneAvviso"));

		if (operazione.getTipologia() != null && !TIPOLOGIE.contains(operazione.getTipologia())) {
			throw new IllegalArgumentException("tipologia non valida: " + operazione.getTipologia());
		}
		if (operazione.getPersonalizzazioneAvviso() != null
				&& !TIPI_CON_PERSONALIZZAZIONE.contains(operazione.getTipo())) {
			throw new IllegalArgumentException("personalizzazioneAvviso non è ammessa per " + operazione.getTipo());
		}
		richiedeRiferimenti(operazione, idDominio);
	}

	private static void richiedeRiferimenti(OperazioneTracciatoV3 operazione, String idDominio) {
		switch (operazione.getTipo()) {
		case ADD_POSIZIONE -> {
			richiede(operazione.getRichiesta(), "richiesta");
			richiede(operazione.getCodDocumento(), "richiesta.codDocumento");
			impostaDominio(operazione.getRichiesta(), idDominio);
		}
		case PATCH_POSIZIONE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiede(operazione.getPatch(), "patch");
		}
		case ADD_DEBITORE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiede(operazione.getRichiesta(), "richiesta");
		}
		case PATCH_DEBITORE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiede(operazione.getDebitore(), "debitore");
			richiede(operazione.getPatch(), "patch");
		}
		case DEL_DEBITORE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiede(operazione.getDebitore(), "debitore");
		}
		case ADD_OPZIONE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiede(operazione.getOpzioni(), "richiesta");
			if (operazione.getDebitore() != null) {
				throw new IllegalArgumentException(
						"'debitore' non è ammesso per ADD_OPZIONE: i debitori sono nella richiesta");
			}
		}
		case ANNULLA_OPZIONE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiedeOpzione(operazione);
		}
		case RIPR_OPZIONE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiede(operazione.getIdOpzionePagamento(), "idOpzionePagamento");
		}
		case SEND_OPZIONE -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiedeOpzione(operazione);
			richiede(operazione.getPatch(), "patch");
		}
		case ADD_PENDENZA -> {
			richiede(operazione.getCodDocumento(), "codDocumento");
			richiedeOpzione(operazione);
			richiede(operazione.getRichiesta(), "richiesta");
		}
		case PUT_PENDENZA -> {
			richiede(operazione.getIdPendenza(), "idPendenza");
			richiede(operazione.getRichiesta(), "richiesta");
		}
		case ANNULLA_PEND, RIPR_PEND -> richiede(operazione.getIdPendenza(), "idPendenza");
		default -> throw new IllegalArgumentException("Tipo di operazione non supportato: " + operazione.getTipo());
		}
	}

	/** L'opzione è indicata dall'UUID oppure da debitore e tipologia. */
	private static void richiedeOpzione(OperazioneTracciatoV3 operazione) {
		if (operazione.getIdOpzionePagamento() == null
				&& (operazione.getDebitore() == null || operazione.getTipologia() == null)) {
			throw new IllegalArgumentException("opzione di pagamento non indicata: servono idOpzionePagamento "
					+ "oppure debitore e tipologia");
		}
	}

	private static void impostaDominio(ObjectNode richiesta, String idDominio) {
		String indicato = testo(richiesta, "idDominio");
		if (indicato != null && !indicato.equals(idDominio)) {
			throw new IllegalArgumentException("idDominio della richiesta [" + indicato
					+ "] diverso da quello del file [" + idDominio + "]");
		}
		richiesta.put("idDominio", idDominio);
	}

	private static TipoOperazione tipoOperazione(String tipo) {
		try {
			TipoOperazione operazione = TipoOperazione.valueOf(tipo);
			if (TIPI.contains(operazione)) {
				return operazione;
			}
		} catch (IllegalArgumentException e) {
			// tipo sconosciuto: stesso scarto di un tipo non v3
		}
		throw new IllegalArgumentException("Tipo di operazione non supportato: " + tipo);
	}

	private static void richiede(Object valore, String nome) {
		if (valore == null) {
			throw new IllegalArgumentException(nome + " obbligatorio");
		}
	}

	/** Valore testuale non vuoto del campo, o null se assente. */
	private static String testo(JsonNode nodo, String campo) {
		JsonNode valore = nodo.path(campo);
		if (valore.isMissingNode() || valore.isNull()) {
			return null;
		}
		if (!valore.isString()) {
			throw new IllegalArgumentException("Il campo '" + campo + "' non è una stringa");
		}
		String testo = valore.asString().trim();
		return testo.isEmpty() ? null : testo;
	}

	private static ObjectNode oggetto(JsonNode nodo, String campo) {
		JsonNode valore = nodo.path(campo);
		if (valore.isMissingNode() || valore.isNull()) {
			return null;
		}
		if (!(valore instanceof ObjectNode oggetto)) {
			throw new IllegalArgumentException("Il campo '" + campo + "' non è un oggetto");
		}
		return oggetto;
	}

	private static ArrayNode elencoDiOggetti(JsonNode nodo, String campo) {
		JsonNode valore = nodo.path(campo);
		if (valore.isMissingNode() || valore.isNull()) {
			return null;
		}
		if (!(valore instanceof ArrayNode elenco) || elenco.isEmpty()) {
			throw new IllegalArgumentException("Il campo '" + campo + "' deve essere un elenco non vuoto");
		}
		for (JsonNode elemento : elenco) {
			if (!elemento.isObject()) {
				throw new IllegalArgumentException("Gli elementi di '" + campo + "' devono essere oggetti");
			}
		}
		return elenco;
	}

	private static JsonNode patch(ObjectNode nodo) {
		JsonNode valore = nodo.path("patch");
		if (valore.isMissingNode() || valore.isNull()) {
			return null;
		}
		if (!valore.isArray() || valore.isEmpty()) {
			throw new IllegalArgumentException("Il campo 'patch' deve essere un elenco non vuoto");
		}
		for (JsonNode elemento : valore) {
			if (!elemento.isObject()) {
				throw new IllegalArgumentException("Gli elementi di 'patch' devono essere oggetti");
			}
		}
		return valore;
	}
}
