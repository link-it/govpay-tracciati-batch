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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MotoreTemplateTest {

	private final MotoreTemplate motore = new MotoreTemplate(iban -> "DOM-" + iban);

	@Test
	void funzioniCsvConIlNomeDelCore() {
		String template = "<#assign u = class[\"it.govpay.core.utils.CSVUtils\"].getInstance()>"
				+ "<#assign r = u.getCSVRecord(linea)>"
				+ "${u.toJsonValue(r, 0)}|${u.toJsonValue(r, 1)}|${u.toJsonValue(r, 9)}|"
				+ "${u.isOperazioneAnnullamento(r, 2)?c}|${u.getCodDominioFromIbanAccredito(r, 0)}|"
				+ "${u.toCsv(\"x;y\", \"a,b\")?trim}";

		assertEquals("\"IT1\"|null|null|true|\"DOM-IT1\"|x;y,\"a,b\"", applica(template, "IT1,,0.00"));
	}

	@Test
	void iValoriJsonSonoCodificati() {
		String template = "<#assign u = class[\"it.govpay.core.utils.CSVUtils\"].getInstance()>"
				+ "{\"causale\": ${u.toJsonValue(u.getCSVRecord(linea), 0)}}";

		String json = applica(template, "\"Quota \"\"Alfa\"\" C:\\dir\tfine\"");

		assertEquals("Quota \"Alfa\" C:\\dir\tfine",
				new tools.jackson.databind.ObjectMapper().readTree(json).path("causale").asString());
	}

	@Test
	void iValoriDelRecordEspongonoIMetodiDelleStringhe() {
		String template = "<#assign r = class[\"it.govpay.core.utils.CSVUtils\"].getInstance().getCSVRecord(linea)>"
				+ "${r.get(0).equals(\"MAI\")?c}|<#assign s = r.get(1)>${s[0..4]}|${s[5..]}";

		assertEquals("true|ENTRO|15", applica(template, "MAI,ENTRO15"));
	}

	@Test
	void separatoreSceltoDalTemplate() {
		String template = "<#assign f = class[\"org.apache.commons.csv.CSVFormat\"].newFormat(';')>"
				+ "<#assign u = class[\"it.govpay.core.utils.CSVUtils\"].getInstance(f)>"
				+ "${u.getCSVRecord(linea).get(1)}";

		assertEquals("b", applica(template, "a;b"));
	}

	@Test
	void contestoModificabileEDateDiAvvisatura() {
		Map<String, Object> context = new HashMap<>();
		Map<String, Object> variabili = new HashMap<>();
		variabili.put("context", context);

		this.motore.applica("t", base64("<#assign d = class[\"it.govpay.core.utils.SimpleDateFormatUtils\"]"
				+ ".getInstance().getDataAvvisatura(\"2027-01-31\", \"dataAvvisatura\")>"
				+ "<#assign x = context?api.put(\"dataAvvisatura\", d)!/>"
				+ "<#assign y = context?api.put(\"tipoOperazione\", \"DEL\")!/>"), variabili);

		assertEquals("DEL", context.get("tipoOperazione"));
		assertEquals(java.util.Date.class, context.get("dataAvvisatura").getClass());
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"${class[\"java.lang.System\"].getProperty(\"user.home\")}",
			"<#assign e = \"freemarker.template.utility.Execute\"?new()>${e(\"id\")}",
			"${context?api.getClass().getName()}",
			"${date.getClass().getName()}",
			"${class[\"it.govpay.core.utils.CSVUtils\"].getInstance().getClass().getName()}",
			"${class[\"org.apache.commons.csv.CSVFormat\"].DEFAULT.getClass().getClassLoader()}",
			"${class[\"it.govpay.core.utils.CSVUtils\"].getInstance().getCSVRecord(linea).get(0).getClass().getName()}",
			"${statics[\"java.lang.System\"]}" })
	void altreClassiNonSonoRaggiungibili(String template) {
		assertThrows(IllegalStateException.class, () -> applica(template, "a"));
	}

	@Test
	void unDatoNonUtilizzabileDaSoloIlMotivo() {
		MotoreTemplate senzaIban = new MotoreTemplate(iban -> {
			throw new ErroreDatiRiga("Iban di accredito [" + iban + "] non censito");
		});
		Map<String, Object> variabili = new HashMap<>();

		IllegalStateException iban = assertThrows(IllegalStateException.class, () -> senzaIban.applica("t",
				base64("${class[\"it.govpay.core.utils.CSVUtils\"].getInstance().getCodDominioFromIbanAccredito(\"IT1\")}"),
				variabili));
		IllegalStateException data = assertThrows(IllegalStateException.class,
				() -> applica("${class[\"it.govpay.core.utils.SimpleDateFormatUtils\"].getInstance()"
						+ ".getDataAvvisatura(\"domani\", \"dataAvvisatura\")?datetime}", "a"));

		assertEquals("Iban di accredito [IT1] non censito", iban.getMessage());
		assertEquals("Il campo dataAvvisatura non contiene una data valida: domani", data.getMessage());
	}

	private String applica(String template, String linea) {
		Map<String, Object> variabili = new HashMap<>();
		variabili.put("linea", linea);
		return this.motore.applica("t", base64(template), variabili);
	}

	private static String base64(String testo) {
		return Base64.getEncoder().encodeToString(testo.getBytes(StandardCharsets.UTF_8));
	}
}
