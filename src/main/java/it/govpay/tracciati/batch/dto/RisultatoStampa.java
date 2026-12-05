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

/**
 * Esito della richiesta di un avviso.
 *
 * @param ok       true se il PDF e' stato prodotto
 * @param pdf      contenuto del PDF
 * @param nomeFile nome del PDF nello ZIP, senza estensione
 * @param errore   motivo del fallimento
 */
public record RisultatoStampa(boolean ok, byte[] pdf, String nomeFile, String errore) {

	public static RisultatoStampa ok(byte[] pdf, String nomeFile) {
		return new RisultatoStampa(true, pdf, nomeFile, null);
	}

	public static RisultatoStampa ko(String errore) {
		return new RisultatoStampa(false, null, null, errore);
	}
}
