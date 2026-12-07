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
package it.govpay.tracciati.batch.csv;

import java.text.ParseException;
import java.util.Calendar;
import java.util.Date;

import org.apache.commons.lang3.time.DateUtils;

/**
 * Funzioni sulle date a disposizione dei template, con il nome
 * {@code class["it.govpay.core.utils.SimpleDateFormatUtils"]}.
 */
public class DateUtilsTemplate {

	private static final String[] SOLO_DATA = { "yyyy-MM-dd" };

	private static final String[] DATA_E_ORA = { "yyyy-MM-dd'T'HH:mm:ssZZ", "yyyy-MM-ddZZ",
			"yyyy-MM-dd'T'HH:mm:ss.SSSZ", "yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm",
			"yyyy-MM-dd'T'HH:mm:ss", "ddMMyyyyHHmmSSsss", "yyyy" };

	/** Punto di accesso usato dai template. */
	public static class Accesso {

		public DateUtilsTemplate getInstance() {
			return new DateUtilsTemplate();
		}
	}

	/** Una data senza orario vale fino alla fine del giorno. */
	public Date getDataAvvisatura(String valore, String nome) {
		try {
			Calendar calendario = Calendar.getInstance();
			calendario.setTime(DateUtils.parseDate(valore, SOLO_DATA));
			calendario.set(Calendar.HOUR_OF_DAY, 23);
			calendario.set(Calendar.MINUTE, 59);
			calendario.set(Calendar.SECOND, 59);
			calendario.set(Calendar.MILLISECOND, 999);
			return calendario.getTime();
		} catch (ParseException e) {
			try {
				return DateUtils.parseDate(valore, DATA_E_ORA);
			} catch (ParseException nonValida) {
				throw new ErroreDatiRiga("Il campo " + nome + " non contiene una data valida: " + valore,
						nonValida);
			}
		}
	}
}
