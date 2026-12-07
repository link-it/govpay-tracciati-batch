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

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * Esito di una singola operazione, registrato in {@code operazioni.dati_risposta} e riportato
 * nell'esito JSON del tracciato. {@code dati} contiene l'avviso di un inserimento riuscito o il
 * {@link FaultEsito} di un'operazione scartata.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonPropertyOrder({ "idA2A", "idPendenza", "tipoOperazione", "stato", "esito", "descrizioneEsito", "numero", "dati" })
public class EsitoOperazionePendenza {
	private String idA2A;
	private String idPendenza;
	private String tipoOperazione;
	private String stato;
	private String esito;
	private String descrizioneEsito;
	private long numero;
	private JsonNode dati;
}
