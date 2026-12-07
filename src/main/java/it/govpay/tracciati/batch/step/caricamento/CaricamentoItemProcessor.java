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

import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.dto.RigaTracciato;
import tools.jackson.databind.node.ObjectNode;

/**
 * Verifica che la riga identifichi la pendenza ({@code idA2A} e {@code idPendenza}). La
 * validazione del contenuto e' delle API che la ricevono.
 *
 * <p>La riga viene sempre propagata: se non valida, porta un messaggio di errore
 * ({@link RigaTracciato#getErrore()}) e l'operazione e' registrata con esito KO.</p>
 */
@Component
public class CaricamentoItemProcessor implements ItemProcessor<RigaTracciato, RigaTracciato> {

	@Override
	public RigaTracciato process(RigaTracciato item) {
		if (!item.isValida()) {
			return item;
		}
		switch (item.getTipoOperazione()) {
		case ADD:
			validaInserimento(item);
			break;
		case DEL:
			validaAnnullamento(item);
			break;
		default:
			item.setErrore("Tipo operazione non supportato: " + item.getTipoOperazione());
			break;
		}
		return item;
	}

	private void validaInserimento(RigaTracciato item) {
		ObjectNode pendenza = item.getPendenza();
		if (pendenza == null) {
			item.setErrore("Pendenza assente");
		} else if (isBlank(pendenza.path("idA2A").asString(""))) {
			item.setErrore("idA2A obbligatorio");
		} else if (isBlank(pendenza.path("idPendenza").asString(""))) {
			item.setErrore("idPendenza obbligatorio");
		}
	}

	private void validaAnnullamento(RigaTracciato item) {
		if (item.getAnnullamento() == null) {
			item.setErrore("Annullamento assente");
		} else if (isBlank(item.getAnnullamento().getIdA2A())) {
			item.setErrore("idA2A obbligatorio per l'annullamento");
		} else if (isBlank(item.getAnnullamento().getIdPendenza())) {
			item.setErrore("idPendenza obbligatorio per l'annullamento");
		}
	}

	private boolean isBlank(String value) {
		return value == null || value.trim().isEmpty();
	}
}
