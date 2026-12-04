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
package it.govpay.tracciati.batch.step.caricamento;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.repository.ApplicazioneAnagraficaRepository;
import it.govpay.tracciati.batch.repository.VersamentoRepository;

/** Documento delle posizioni debitorie gia' presenti per le pendenze di un insieme di righe. */
@Component
class DocumentiSalvati {

	private static final int DIMENSIONE_BLOCCO = 500;

	private final ApplicazioneAnagraficaRepository applicazioneRepository;
	private final VersamentoRepository versamentoRepository;

	DocumentiSalvati(ApplicazioneAnagraficaRepository applicazioneRepository,
			VersamentoRepository versamentoRepository) {
		this.applicazioneRepository = applicazioneRepository;
		this.versamentoRepository = versamentoRepository;
	}

	/** Le pendenze non presenti non compaiono nel risultato. */
	Map<ChiavePendenza, String> di(List<RigaTracciato> righe) {
		Map<String, Set<String>> perApplicazione = new LinkedHashMap<>();
		for (RigaTracciato riga : righe) {
			if (riga.getPendenza() == null && riga.getAnnullamento() == null) {
				continue;
			}
			ChiavePendenza chiave = ChiavePendenza.di(riga);
			perApplicazione.computeIfAbsent(chiave.idA2A(), k -> new LinkedHashSet<>()).add(chiave.idPendenza());
		}
		Map<ChiavePendenza, String> documenti = new HashMap<>();
		perApplicazione.forEach((idA2A, pendenze) -> this.applicazioneRepository.findId(idA2A)
				.ifPresent(idApplicazione -> {
					List<String> codici = List.copyOf(pendenze);
					for (int i = 0; i < codici.size(); i += DIMENSIONE_BLOCCO) {
						List<String> blocco = codici.subList(i, Math.min(i + DIMENSIONE_BLOCCO, codici.size()));
						this.versamentoRepository.findDocumenti(idApplicazione, blocco)
								.forEach(r -> documenti.put(new ChiavePendenza(idA2A, (String) r[0]), (String) r[1]));
					}
				}));
		return documenti;
	}
}
