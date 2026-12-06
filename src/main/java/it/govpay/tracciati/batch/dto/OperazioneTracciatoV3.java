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

import it.govpay.tracciati.batch.entity.TipoOperazione;
import lombok.Data;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Una operazione di un tracciato v3, con i riferimenti e il corpo come scritti nel file.
 * Un'operazione non valida porta il motivo dello scarto in {@link #getErrore()}.
 */
@Data
public class OperazioneTracciatoV3 {

	/** Posizione dell'operazione nel file, da 1. */
	private long linea;

	/** Identificativo dell'operazione, univoco nel file. */
	private String id;

	private TipoOperazione tipo;

	private String idA2A;

	/** Codice della posizione: nei riferimenti, oppure quello della richiesta di {@code ADD_POSIZIONE}. */
	private String codDocumento;

	/** Identificativo del debitore. */
	private String debitore;

	private String tipologia;

	private String idOpzionePagamento;

	private String idPendenza;

	private ObjectNode richiesta;

	/** Opzioni di {@code ADD_OPZIONE}, nella forma del contratto: una voce per debitore della posizione. */
	private ArrayNode opzioni;

	/** JSON Patch da applicare. */
	private JsonNode patch;

	/** Personalizzazione dell'avviso, solo sulle operazioni della posizione. */
	private ObjectNode personalizzazioneAvviso;

	/** L'operazione come scritta nel file, conservata come richiesta dell'operazione. */
	private String jsonRichiesta;

	/** Motivo dello scarto; null se l'operazione è valida. */
	private String errore;

	public boolean isValida() {
		return this.errore == null;
	}
}
