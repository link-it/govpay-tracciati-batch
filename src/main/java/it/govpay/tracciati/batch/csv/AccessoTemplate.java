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

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Date;
import java.util.Map;
import java.util.Set;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import freemarker.ext.beans.ClassMemberAccessPolicy;
import freemarker.ext.beans.MemberAccessPolicy;

/**
 * Membri Java richiamabili dai template: quelli degli oggetti messi a disposizione dal batch,
 * dei record e dei formati CSV, delle stringhe, delle date e delle mappe. Nessun costruttore e
 * mai {@code getClass}.
 */
final class AccessoTemplate implements MemberAccessPolicy {

	private static final Set<Class<?>> CLASSI = Set.of(CsvUtilsTemplate.class, CsvUtilsTemplate.Accesso.class,
			DateUtilsTemplate.class, DateUtilsTemplate.Accesso.class, CSVRecord.class, CSVFormat.class, Date.class, String.class,
			ModelloEsito.Applicazione.class, ModelloEsito.Dominio.class, ModelloEsito.Versamento.class,
			ModelloEsito.Anagrafica.class, ModelloEsito.TipoDebitore.class, ModelloEsito.Documento.class);

	private static final Set<String> METODI_MAPPA = Set.of("put", "putAll", "get", "remove", "containsKey",
			"containsValue", "isEmpty", "size", "keySet", "values", "entrySet");

	@Override
	public ClassMemberAccessPolicy forClass(Class<?> classe) {
		boolean ammessa = CLASSI.contains(classe);
		boolean mappa = Map.class.isAssignableFrom(classe);
		return new ClassMemberAccessPolicy() {
			@Override
			public boolean isMethodExposed(Method metodo) {
				if (metodo.getName().equals("getClass") || metodo.getDeclaringClass() == Object.class) {
					return false;
				}
				return ammessa || (mappa && METODI_MAPPA.contains(metodo.getName()));
			}

			@Override
			public boolean isConstructorExposed(Constructor<?> costruttore) {
				return false;
			}

			@Override
			public boolean isFieldExposed(Field campo) {
				return ammessa;
			}
		};
	}

	@Override
	public boolean isToStringAlwaysExposed() {
		return true;
	}
}
