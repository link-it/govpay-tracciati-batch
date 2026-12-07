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

import java.util.function.Function;

import org.apache.commons.csv.CSVFormat;

import freemarker.template.ObjectWrapper;
import freemarker.template.TemplateHashModel;
import freemarker.template.TemplateModel;
import freemarker.template.TemplateModelException;

/** La variabile {@code class} dei template: da' accesso solo alle classi elencate. */
final class ClassiTemplate implements TemplateHashModel {

	private final ObjectWrapper wrapper;
	private final TemplateHashModel statiche;
	private final Function<String, String> dominioDaIban;

	ClassiTemplate(ObjectWrapper wrapper, TemplateHashModel statiche, Function<String, String> dominioDaIban) {
		this.wrapper = wrapper;
		this.statiche = statiche;
		this.dominioDaIban = dominioDaIban;
	}

	@Override
	public TemplateModel get(String nome) throws TemplateModelException {
		return switch (nome) {
			case "it.govpay.core.utils.CSVUtils" -> this.wrapper.wrap(new CsvUtilsTemplate.Accesso(this.dominioDaIban));
			case "it.govpay.core.utils.SimpleDateFormatUtils" -> this.wrapper.wrap(new DateUtilsTemplate.Accesso());
			case "org.apache.commons.csv.CSVFormat" -> this.statiche.get(CSVFormat.class.getName());
			default -> throw new TemplateModelException("Classe non disponibile nei template: " + nome);
		};
	}

	@Override
	public boolean isEmpty() {
		return false;
	}
}
