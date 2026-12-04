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

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.csv.ModelloEsito;
import it.govpay.tracciati.batch.dto.EsitoOperazionePendenza;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.ApplicazioneAnagraficaRepository;
import it.govpay.tracciati.batch.repository.VersamentoRepository;
import tools.jackson.databind.JsonNode;

/**
 * Variabili del template di risposta di un tracciato CSV che descrivono la pendenza di
 * un'operazione: {@code applicazione}, {@code versamento}, {@code documento}, {@code dominio},
 * {@code idDominio} e {@code idTipoVersamento}. Quelle non ricavabili non sono valorizzate.
 */
@Component
public class VariabiliEsitoCsv {

	/** Codici di documento generati per le pendenze senza documento. */
	private static final Pattern DOCUMENTO_GENERATO = Pattern.compile("MIGR-.*|[0-9a-f]{32}");

	private final ApplicazioneAnagraficaRepository applicazioneRepository;
	private final VersamentoRepository versamentoRepository;

	public VariabiliEsitoCsv(ApplicazioneAnagraficaRepository applicazioneRepository,
			VersamentoRepository versamentoRepository) {
		this.applicazioneRepository = applicazioneRepository;
		this.versamentoRepository = versamentoRepository;
	}

	public void aggiungi(Map<String, Object> variabili, Tracciato tracciato, EsitoOperazionePendenza esito) {
		if (tracciato.getCodDominio() != null) {
			variabili.put("idDominio", tracciato.getCodDominio());
			variabili.put("dominio", new ModelloEsito.Dominio(tracciato.getCodDominio()));
		}
		if (tracciato.getCodTipoVersamento() != null) {
			variabili.put("idTipoVersamento", tracciato.getCodTipoVersamento());
		}
		if (esito.getIdA2A() == null) {
			return;
		}
		this.applicazioneRepository.findId(esito.getIdA2A()).ifPresent(idApplicazione -> {
			variabili.put("applicazione", new ModelloEsito.Applicazione(esito.getIdA2A()));
			if (esito.getIdPendenza() != null) {
				List<Object[]> righe = this.versamentoRepository.findDatiEsito(idApplicazione, esito.getIdPendenza());
				if (!righe.isEmpty()) {
					pendenza(variabili, esito, righe.get(0));
				}
			}
		});
	}

	private static void pendenza(Map<String, Object> variabili, EsitoOperazionePendenza esito, Object[] riga) {
		String codDocumento = documentoDellEsito(esito);
		if (codDocumento == null && riga[3] != null && !DOCUMENTO_GENERATO.matcher(testo(riga[3])).matches()) {
			codDocumento = testo(riga[3]);
		}
		String[] debitore = new String[11];
		for (int i = 0; i < debitore.length; i++) {
			debitore[i] = testo(riga[4 + i]);
		}
		Long idDocumento = codDocumento == null || riga[2] == null ? null : ((Number) riga[2]).longValue();
		variabili.put("versamento", new ModelloEsito.Versamento(esito.getIdPendenza(), testo(riga[0]), idDocumento,
				new ModelloEsito.Anagrafica(debitore)));
		if (codDocumento != null) {
			variabili.put("documento", new ModelloEsito.Documento(codDocumento));
		}
		if (riga[1] != null) {
			variabili.put("idTipoVersamento", testo(riga[1]));
		}
	}

	private static String documentoDellEsito(EsitoOperazionePendenza esito) {
		if (esito.getDati() == null) {
			return null;
		}
		JsonNode numero = esito.getDati().path("numeroDocumento");
		return numero.isString() ? numero.asString() : null;
	}

	private static String testo(Object valore) {
		return valore == null ? null : valore.toString();
	}
}
