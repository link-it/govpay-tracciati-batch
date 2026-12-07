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
package it.govpay.tracciati.batch.stampe;

import tools.jackson.databind.node.ObjectNode;

/**
 * Avviso da richiedere a {@code govpay-pendenze-api}: per posizione debitoria e debitore se la
 * pendenza ha un documento, altrimenti per pendenza.
 *
 * @param idA2A                applicazione della pendenza
 * @param idPendenza           pendenza di riferimento
 * @param idPosizioneDebitoria posizione debitoria del documento, o null
 * @param idDebitore           debitore di cui stampare l'avviso del documento
 * @param personalizzazione    corpo della richiesta: lingua secondaria e testi dell'avviso
 * @param nomeFile             nome del PDF nello ZIP, senza estensione
 * @param pendenze             pendenze del tracciato coperte dall'avviso
 */
public record RichiestaAvviso(String idA2A, String idPendenza, String idPosizioneDebitoria, String idDebitore,
		ObjectNode personalizzazione, String nomeFile, int pendenze) {
}
