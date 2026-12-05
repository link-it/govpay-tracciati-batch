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

import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import it.govpay.tracciati.batch.csv.ErroreDatiRiga;
import it.govpay.tracciati.batch.csv.MotoreTemplate;
import it.govpay.tracciati.batch.repository.DominioAnagraficaRepository;

/** Trasformazione delle righe e dell'esito dei tracciati CSV tramite template FreeMarker. */
@Service
public class TrasformazioneCsvService {

	private static final String CONTEXT = "context";

	private final MotoreTemplate motore;

	@Autowired
	public TrasformazioneCsvService(DominioAnagraficaRepository dominioRepository) {
		this.motore = new MotoreTemplate(iban -> dominioRepository.findCodDominioByIban(iban)
				.orElseThrow(() -> new ErroreDatiRiga("Iban di accredito [" + iban + "] non censito")));
	}

	/**
	 * Riga trasformata.
	 *
	 * @param output         risultato del template di richiesta
	 * @param tipoOperazione {@code tipoOperazione} impostato dal template in {@code context}, o null
	 */
	public record RigaTrasformata(String output, String tipoOperazione) {
	}

	public RigaTrasformata trasformaRigaCsv(String templateRichiestaBase64, String lineaCsv, String codDominio,
			String codTipoVersamento) {
		Map<String, Object> variabili = new HashMap<>();
		Map<String, Object> context = new HashMap<>();
		variabili.put(CONTEXT, context);
		variabili.put("lineaCsvRichiesta", lineaCsv);
		if (codDominio != null) {
			variabili.put("idDominio", codDominio);
		}
		if (codTipoVersamento != null) {
			variabili.put("idTipoVersamento", codTipoVersamento);
		}
		String output = this.motore.applica("csvRichiesta", templateRichiestaBase64, variabili);
		Object tipo = context.get("tipoOperazione");
		return new RigaTrasformata(output, tipo == null ? null : tipo.toString());
	}

	/** Applica il template di risposta. */
	public String applica(String nomeTemplate, String templateBase64, Map<String, Object> variabili) {
		return this.motore.applica(nomeTemplate, templateBase64, variabili);
	}
}
