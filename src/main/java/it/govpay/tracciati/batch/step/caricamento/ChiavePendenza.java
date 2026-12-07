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

import it.govpay.tracciati.batch.dto.RigaTracciato;
import tools.jackson.databind.node.ObjectNode;

/** Identificativo della pendenza su cui opera una riga del tracciato. */
record ChiavePendenza(String idA2A, String idPendenza) {

	static ChiavePendenza di(RigaTracciato riga) {
		ObjectNode pendenza = riga.getPendenza();
		if (pendenza != null) {
			return new ChiavePendenza(pendenza.path("idA2A").asString(""), pendenza.path("idPendenza").asString(""));
		}
		return new ChiavePendenza(String.valueOf(riga.getAnnullamento().getIdA2A()),
				String.valueOf(riga.getAnnullamento().getIdPendenza()));
	}
}
