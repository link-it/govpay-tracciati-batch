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

import it.govpay.tracciati.batch.entity.FormatoTracciato;
import it.govpay.tracciati.batch.entity.Tracciato;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Versione di un tracciato JSON, ricavata dal contenuto: senza {@code versione} è v2, con
 * {@code versione: 3} è v3. Ogni altro valore, e i campi dell'altra versione, sono rifiutati.
 */
public enum VersioneTracciato {
	V2, V3;

	/**
	 * Versione di un tracciato gia' caricato: v3 solo se e' un JSON che la dichiara, altrimenti v2
	 * (compreso un contenuto assente o non leggibile, che l'elaborazione ha gia' rifiutato).
	 */
	public static VersioneTracciato di(Tracciato tracciato, ObjectMapper objectMapper) {
		if (tracciato.getFormato() != FormatoTracciato.JSON || tracciato.getRawRichiesta() == null) {
			return V2;
		}
		try {
			return di(objectMapper.readTree(tracciato.getRawRichiesta()));
		} catch (JacksonException | IllegalArgumentException e) {
			return V2;
		}
	}

	/**
	 * @throws IllegalArgumentException se la versione non è supportata o il file mescola i campi
	 *         delle due versioni
	 */
	public static VersioneTracciato di(JsonNode contenuto) {
		JsonNode versione = contenuto.path("versione");
		boolean haCampiV2 = contenuto.has("inserimenti") || contenuto.has("annullamenti");
		if (versione.isMissingNode()) {
			if (contenuto.has("operazioni")) {
				throw new IllegalArgumentException("'operazioni' richiede 'versione': 3");
			}
			return V2;
		}
		if (!versione.isIntegralNumber() || versione.intValue() != 3) {
			throw new IllegalArgumentException("Versione del tracciato non supportata: " + versione);
		}
		if (haCampiV2) {
			throw new IllegalArgumentException("'inserimenti' e 'annullamenti' non sono ammessi con 'versione': 3");
		}
		return V3;
	}
}
