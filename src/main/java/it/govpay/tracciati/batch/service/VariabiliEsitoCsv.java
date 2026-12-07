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

import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.csv.ModelloEsito;
import it.govpay.tracciati.batch.dto.EsitoOperazionePendenza;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.ApplicazioneAnagraficaRepository;
import it.govpay.tracciati.batch.repository.VersamentoRepository;

/**
 * Variabili del template di risposta di un tracciato CSV che descrivono la pendenza di
 * un'operazione: {@code applicazione}, {@code versamento}, {@code documento}, {@code dominio},
 * {@code idDominio} e {@code idTipoVersamento}. Quelle non ricavabili non sono valorizzate.
 */
@Component
public class VariabiliEsitoCsv {

	private final ApplicazioneAnagraficaRepository applicazioneRepository;
	private final VersamentoRepository versamentoRepository;

	public VariabiliEsitoCsv(ApplicazioneAnagraficaRepository applicazioneRepository,
			VersamentoRepository versamentoRepository) {
		this.applicazioneRepository = applicazioneRepository;
		this.versamentoRepository = versamentoRepository;
	}

	/**
	 * @param codDocumento documento della pendenza come compare nel nome del PDF, null se la
	 *                     pendenza non e' in un documento
	 */
	public void aggiungi(Map<String, Object> variabili, Tracciato tracciato, EsitoOperazionePendenza esito,
			String codDocumento) {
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
					pendenza(variabili, esito, righe.get(0), codDocumento);
				}
			}
		});
	}

	private static void pendenza(Map<String, Object> variabili, EsitoOperazionePendenza esito, Object[] riga,
			String codDocumento) {
		String[] debitore = new String[11];
		for (int i = 0; i < debitore.length; i++) {
			debitore[i] = testo(riga[3 + i]);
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

	private static String testo(Object valore) {
		return valore == null ? null : valore.toString();
	}
}
