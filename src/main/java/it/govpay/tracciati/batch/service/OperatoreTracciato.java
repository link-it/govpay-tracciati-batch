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

import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.OperatoreRepository;

/** Operatore che ha caricato un tracciato. */
@Component
public class OperatoreTracciato {

	private final OperatoreRepository operatoreRepository;

	public OperatoreTracciato(OperatoreRepository operatoreRepository) {
		this.operatoreRepository = operatoreRepository;
	}

	/** Principal dell'operatore, o null se il tracciato non lo indica. */
	public String principal(Tracciato tracciato) {
		return tracciato.getIdOperatore() == null ? null
				: this.operatoreRepository.findPrincipal(tracciato.getIdOperatore()).orElse(null);
	}
}
