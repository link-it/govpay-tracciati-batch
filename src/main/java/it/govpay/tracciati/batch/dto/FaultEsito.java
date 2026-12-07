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
package it.govpay.tracciati.batch.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;

/** Motivo dello scarto di un'operazione. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({ "categoria", "codice", "descrizione", "dettaglio" })
public record FaultEsito(String categoria, String codice, String descrizione, String dettaglio) {

	public static FaultEsito richiestaNonValida(String dettaglio) {
		return new FaultEsito("RICHIESTA", "400000", "Richiesta non valida", dettaglio);
	}

	public static FaultEsito nonAutorizzato(String dettaglio) {
		return new FaultEsito("AUTORIZZAZIONE", "403000", "Operazione non autorizzata", dettaglio);
	}

	public static FaultEsito erroreInterno(String dettaglio) {
		return new FaultEsito("INTERNO", "500000", "Errore Interno", dettaglio);
	}
}
