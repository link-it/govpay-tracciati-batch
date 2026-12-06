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

import java.util.Optional;
import java.util.Set;

import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.FaultEsito;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Esito negativo di una risposta non positiva di {@code govpay-pendenze-api}. Le risposte 400, 403,
 * 404, 409 e 422 riportano il motivo indicato da pendenze-api; le risposte 5xx hanno esito
 * incerto, perche' l'operazione potrebbe essere stata eseguita. Se la risposta indica un codice di
 * esito, e' quello l'esito dell'operazione.
 */
final class RifiutoPendenzeApi {

	private static final Set<Integer> RIFIUTI = Set.of(400, 403, 404, 409, 422);

	private RifiutoPendenzeApi() {
	}

	static EsitoCaricamento esito(RispostaPendenze risposta, ObjectMapper objectMapper) {
		Optional<JsonNode> problema = leggi(objectMapper, risposta.body());
		Optional<String> motivo = problema.map(RifiutoPendenzeApi::descrizione).filter(d -> !d.isBlank());
		String codice = problema.map(n -> testo(n, "codice")).orElse(null);
		EsitoCaricamento esito;
		if (codice != null) {
			JsonNode n = problema.get();
			esito = EsitoCaricamento.ko(codice, new FaultEsito(testo(n, "categoria"), codice, testo(n, "descrizione"),
					motivo.orElse("Richiesta rifiutata da govpay-pendenze-api (HTTP " + risposta.stato() + ")")));
		} else {
			esito = EsitoCaricamento.ko(fault(risposta.stato(), dettaglioNegativo(risposta.stato(), motivo)));
		}
		esito.setIncerto(risposta.stato() >= 500);
		return esito;
	}

	private static FaultEsito fault(int stato, String dettaglio) {
		if (!RIFIUTI.contains(stato)) {
			return FaultEsito.erroreInterno(dettaglio);
		}
		return stato == 403 ? FaultEsito.nonAutorizzato(dettaglio) : FaultEsito.richiestaNonValida(dettaglio);
	}

	private static String dettaglioNegativo(int stato, Optional<String> motivo) {
		if (RIFIUTI.contains(stato)) {
			return motivo.orElse("Richiesta rifiutata da govpay-pendenze-api (HTTP " + stato + ")");
		}
		String dettaglio = "govpay-pendenze-api ha risposto HTTP " + stato
				+ motivo.map(m -> ": " + m).orElse("");
		return stato >= 500 ? "Esito incerto, l'operazione potrebbe essere stata eseguita: " + dettaglio : dettaglio;
	}

	/** {@code detail} del problema (RFC 7807) della risposta; {@code title} se manca il dettaglio. */
	private static String descrizione(JsonNode problema) {
		String dettaglio = testo(problema, "detail");
		if (dettaglio != null) {
			return dettaglio;
		}
		String titolo = testo(problema, "title");
		return titolo == null ? "" : titolo;
	}

	private static String testo(JsonNode nodo, String campo) {
		JsonNode valore = nodo.path(campo);
		return valore.isString() && !valore.asString().isBlank() ? valore.asString() : null;
	}

	private static Optional<JsonNode> leggi(ObjectMapper objectMapper, byte[] body) {
		if (body == null || body.length == 0) {
			return Optional.empty();
		}
		try {
			return Optional.of(objectMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
					.readTree(body));
		} catch (JacksonException e) {
			return Optional.empty();
		}
	}
}
