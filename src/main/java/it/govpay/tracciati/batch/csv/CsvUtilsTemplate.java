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

import java.io.IOException;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.function.Function;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;

import tools.jackson.databind.ObjectMapper;

/**
 * Funzioni CSV a disposizione dei template, con il nome
 * {@code class["it.govpay.core.utils.CSVUtils"]}.
 */
public class CsvUtilsTemplate {

	private static final String NULLO = "null";
	private static final ObjectMapper JSON = new ObjectMapper();

	private final CSVFormat formato;
	private final Function<String, String> dominioDaIban;

	CsvUtilsTemplate(CSVFormat formato, Function<String, String> dominioDaIban) {
		this.formato = formato;
		this.dominioDaIban = dominioDaIban;
	}

	/** Punto di accesso usato dai template. */
	public static class Accesso {

		private final Function<String, String> dominioDaIban;

		Accesso(Function<String, String> dominioDaIban) {
			this.dominioDaIban = dominioDaIban;
		}

		public CsvUtilsTemplate getInstance() {
			return new CsvUtilsTemplate(CSVFormat.DEFAULT, this.dominioDaIban);
		}

		public CsvUtilsTemplate getInstance(CSVFormat formato) {
			return new CsvUtilsTemplate(formato == null ? CSVFormat.RFC4180 : formato, this.dominioDaIban);
		}
	}

	public CSVRecord getCSVRecord(String linea) throws IOException {
		try (CSVParser parser = CSVParser.parse(linea, this.formato)) {
			return parser.getRecords().get(0);
		}
	}

	public boolean isEmpty(CSVRecord record, int posizione) {
		return posizione >= record.size() || record.get(posizione).isEmpty();
	}

	/** I valori non vuoti delle posizioni indicate, come stringa JSON; {@code null} se sono tutti vuoti. */
	public String toJsonValue(CSVRecord record, int... posizioni) {
		String valore = unisci(record, posizioni);
		return valore.isEmpty() ? NULLO : stringaJson(valore);
	}

	public String toCsv(String... valori) throws IOException {
		StringWriter writer = new StringWriter();
		try (CSVPrinter printer = new CSVPrinter(writer, this.formato)) {
			printer.printRecord(Arrays.asList((Object[]) valori));
		}
		return writer.toString();
	}

	/** Vero se la posizione indicata contiene un numero pari a zero. */
	public boolean isOperazioneAnnullamento(CSVRecord record, int posizione) {
		if (isEmpty(record, posizione)) {
			return false;
		}
		try {
			return Double.parseDouble(record.get(posizione)) == 0d;
		} catch (NumberFormatException e) {
			return false;
		}
	}

	public String getCodDocumento(CSVRecord record, int posizione) {
		return posizione < record.size() ? record.get(posizione) : null;
	}

	public String getDelimiter() {
		return this.formato.getDelimiterString();
	}

	public String getCodDominioFromIbanAccredito(CSVRecord record, int... posizioni) {
		String iban = unisci(record, posizioni);
		return iban.isEmpty() ? NULLO : stringaJson(getCodDominioFromIbanAccredito(iban));
	}

	public String getCodDominioFromIbanAccredito(String iban) {
		return this.dominioDaIban.apply(iban);
	}

	private static String stringaJson(String valore) {
		return JSON.writeValueAsString(valore);
	}

	private String unisci(CSVRecord record, int... posizioni) {
		StringBuilder valori = new StringBuilder();
		for (int posizione : posizioni) {
			if (!isEmpty(record, posizione)) {
				valori.append(record.get(posizione)).append(' ');
			}
		}
		return valori.toString().trim();
	}
}
