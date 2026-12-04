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
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import freemarker.core.TemplateClassResolver;
import freemarker.ext.beans.BeansWrapper;
import freemarker.ext.beans.BeansWrapperBuilder;
import freemarker.template.Configuration;
import freemarker.template.DefaultObjectWrapperBuilder;
import freemarker.template.Template;
import freemarker.template.TemplateException;
import freemarker.template.TemplateExceptionHandler;

/**
 * Applicazione dei template FreeMarker dei tracciati CSV. Ai template sono disponibili
 * {@code class} (vedi {@link ClassiTemplate}), {@code context}, {@code responseMap} e
 * {@code date}; non possono istanziare classi con {@code ?new}.
 */
public class MotoreTemplate {

	private final Configuration configurazione;
	/** Wrapper degli oggetti raggiunti da {@code class}: anche le stringhe ne espongono i metodi. */
	private final BeansWrapper wrapperClassi;
	private final Function<String, String> dominioDaIban;

	public MotoreTemplate(Function<String, String> dominioDaIban) {
		this.dominioDaIban = dominioDaIban;
		AccessoTemplate accesso = new AccessoTemplate();
		BeansWrapperBuilder classi = new BeansWrapperBuilder(Configuration.VERSION_2_3_34);
		classi.setMemberAccessPolicy(accesso);
		this.wrapperClassi = classi.build();
		DefaultObjectWrapperBuilder variabili = new DefaultObjectWrapperBuilder(Configuration.VERSION_2_3_34);
		variabili.setMemberAccessPolicy(accesso);
		this.configurazione = new Configuration(Configuration.VERSION_2_3_34);
		this.configurazione.setObjectWrapper(variabili.build());
		this.configurazione.setDefaultEncoding(StandardCharsets.UTF_8.name());
		this.configurazione.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
		this.configurazione.setLogTemplateExceptions(false);
		this.configurazione.setNumberFormat("computer");
		this.configurazione.setWrapUncheckedExceptions(true);
		this.configurazione.setAPIBuiltinEnabled(true);
		this.configurazione.setNewBuiltinClassResolver(TemplateClassResolver.ALLOWS_NOTHING_RESOLVER);
	}

	/**
	 * @param nome           nome logico del template, per i messaggi di errore
	 * @param templateBase64 template in Base64, eventualmente tra virgolette
	 * @param variabili      variabili esposte al template; vi sono aggiunte quelle comuni
	 */
	public String applica(String nome, String templateBase64, Map<String, Object> variabili) {
		variabili.putIfAbsent("date", new Date());
		variabili.putIfAbsent("context", new HashMap<String, Object>());
		variabili.putIfAbsent("responseMap", new HashMap<String, Object>());
		variabili.put("class", new ClassiTemplate(this.wrapperClassi, this.wrapperClassi.getStaticModels(), this.dominioDaIban));
		try {
			Template template = new Template(nome, new StringReader(decodifica(templateBase64)), this.configurazione);
			StringWriter writer = new StringWriter();
			template.process(variabili, writer);
			return writer.toString();
		} catch (IOException | TemplateException | RuntimeException e) {
			throw new IllegalStateException(motivo(nome, e), e);
		}
	}

	private static String motivo(String nome, Exception errore) {
		for (Throwable causa = errore; causa != null; causa = causa.getCause()) {
			if (causa instanceof ErroreDatiRiga) {
				return causa.getMessage();
			}
		}
		return "Errore nell'applicazione del template FreeMarker [" + nome + "]: " + errore.getMessage();
	}

	private static String decodifica(String templateBase64) {
		String valore = templateBase64;
		if (valore.startsWith("\"")) {
			valore = valore.substring(1);
		}
		if (valore.endsWith("\"")) {
			valore = valore.substring(0, valore.length() - 1);
		}
		return new String(Base64.getDecoder().decode(valore), StandardCharsets.UTF_8);
	}
}
