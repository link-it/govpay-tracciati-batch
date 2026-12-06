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
package it.govpay.tracciati.batch.entity;

/** Tipo di operazione su una linea del tracciato (colonna {@code operazioni.tipo_operazione}). */
public enum TipoOperazione {
	/** Inserimento pendenza. */
	ADD,
	/** Annullamento pendenza. */
	DEL,
	INC,
	N_V,

	/** Creazione di una posizione debitoria con debitori, opzioni e pendenze (tracciato v3). */
	ADD_POSIZIONE,
	/** Aggiornamento di descrizione e data di pubblicazione della posizione. */
	PATCH_POSIZIONE,
	ADD_DEBITORE,
	PATCH_DEBITORE,
	DEL_DEBITORE,
	ADD_OPZIONE,
	ANNULLA_OPZIONE,
	RIPR_OPZIONE,
	/** Notifica SEND dell'opzione di pagamento. */
	SEND_OPZIONE,
	ADD_PENDENZA,
	PUT_PENDENZA,
	ANNULLA_PEND,
	RIPR_PEND
}
