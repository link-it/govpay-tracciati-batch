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

import java.util.Date;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.config.BatchProperties;
import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.FaultEsito;
import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.service.CaricamentoServiceV3;
import it.govpay.tracciati.batch.service.CaricamentoServiceV3.PosizionePendenza;
import tools.jackson.databind.ObjectMapper;

/**
 * Esegue le operazioni di un tracciato v3 nell'ordine del file, in una sola fase. Le operazioni
 * della stessa posizione, o della stessa pendenza creata nel file, sono eseguite in sequenza
 * ({@link DipendenzeV3}); le sequenze diverse sono distribuite in lotti paralleli.
 *
 * <p>Un'operazione che dipende da una operazione fallita, scartata o con esito incerto non e'
 * eseguita, e il suo esito lo dice. Prima della chiamata l'operazione e' registrata con esito
 * negativo non noto, poi aggiornata con l'esito ottenuto: alla ripartenza sono eseguite solo le
 * operazioni mai registrate.</p>
 */
@Component
public class EsecuzioneCaricamentoV3 {

	private static final Set<TipoOperazione> TIPI = EnumSet.range(TipoOperazione.ADD_POSIZIONE,
			TipoOperazione.RIPR_PEND);

	private enum Risultato {
		RIUSCITA, FALLITA, INCERTA
	}

	private final CaricamentoServiceV3 caricamentoService;
	private final OperazioneRepository operazioneRepository;
	private final BatchProperties batchProperties;
	private final ObjectMapper objectMapper;

	public EsecuzioneCaricamentoV3(CaricamentoServiceV3 caricamentoService, OperazioneRepository operazioneRepository,
			BatchProperties batchProperties, ObjectMapper objectMapper) {
		this.caricamentoService = caricamentoService;
		this.operazioneRepository = operazioneRepository;
		this.batchProperties = batchProperties;
		this.objectMapper = objectMapper;
	}

	public void esegui(Tracciato tracciato, TracciatoPendenza beanDati, List<OperazioneTracciatoV3> operazioni,
			AsyncTaskExecutor executor) {
		RegistroOperazioniV3 registro = new RegistroOperazioniV3(this.operazioneRepository, this.objectMapper,
				tracciato);
		Map<Long, Risultato> risultati = new ConcurrentHashMap<>(registrate(tracciato.getId()));
		Map<Long, OperazioneTracciatoV3> perLinea = new HashMap<>();
		operazioni.forEach(operazione -> perLinea.put(operazione.getLinea(), operazione));
		Map<Long, List<Long>> dipendenze = DipendenzeV3.dipendenze(operazioni);

		beanDati.setNumAddTotali(operazioni.size());
		List<OperazioneTracciatoV3> daEseguire = operazioni.stream()
				.filter(operazione -> !risultati.containsKey(operazione.getLinea()))
				.toList();
		Map<List<String>, String> posizioni = new HashMap<>();
		Set<List<String>> fuoriDominio = ConcurrentHashMap.newKeySet();
		posizioniDelleEsistenti(tracciato, daEseguire, posizioni, fuoriDominio);
		LottiParalleli.esegui(DipendenzeV3.sequenze(daEseguire, posizioni), this.batchProperties.getCaricamentoChunkSize(),
				lotto -> lotto.forEach(operazione -> elabora(operazione, tracciato, registro, risultati, perLinea,
						dipendenze, fuoriDominio)),
				executor);

		aggiornaContatori(tracciato.getId(), beanDati);
	}

	/**
	 * Legge una sola volta la posizione di ogni pendenza esistente a cui il file si riferisce, e
	 * distingue quelle di un altro dominio, su cui non si scrive.
	 */
	private void posizioniDelleEsistenti(Tracciato tracciato, List<OperazioneTracciatoV3> operazioni,
			Map<List<String>, String> posizioni, Set<List<String>> fuoriDominio) {
		for (List<String> pendenza : DipendenzeV3.pendenzeEsistenti(operazioni)) {
			PosizionePendenza posizione = this.caricamentoService.posizioneDellaPendenza(tracciato, pendenza.get(0),
					pendenza.get(1));
			if (posizione.fuoriDominio()) {
				fuoriDominio.add(pendenza);
			} else if (posizione.codDocumento() != null) {
				posizioni.put(pendenza, posizione.codDocumento());
			}
		}
	}

	private void elabora(OperazioneTracciatoV3 operazione, Tracciato tracciato, RegistroOperazioniV3 registro,
			Map<Long, Risultato> risultati, Map<Long, OperazioneTracciatoV3> perLinea,
			Map<Long, List<Long>> dipendenze, Set<List<String>> fuoriDominio) {
		long linea = operazione.getLinea();
		if (!operazione.isValida()) {
			registro.registra(operazione, EsitoCaricamento.ko(FaultEsito.richiestaNonValida(operazione.getErrore())));
			risultati.put(linea, Risultato.FALLITA);
			return;
		}
		if (operazione.getIdPendenza() != null
				&& fuoriDominio.contains(List.of(operazione.getIdA2A(), operazione.getIdPendenza()))) {
			registro.registra(operazione, EsitoCaricamento.ko(FaultEsito.richiestaNonValida(
					"La pendenza [" + operazione.getIdPendenza() + "] non appartiene al dominio del tracciato")));
			risultati.put(linea, Risultato.FALLITA);
			return;
		}
		String motivo = motivoNonEseguita(dipendenze.getOrDefault(linea, List.of()), risultati, perLinea);
		if (motivo != null) {
			registro.registra(operazione, EsitoCaricamento.ko(FaultEsito.richiestaNonValida(motivo)));
			risultati.put(linea, Risultato.FALLITA);
			return;
		}
		registro.registra(operazione, EsitoCaricamento.ko(FaultEsito.erroreInterno(CaricamentoItemWriter.ESITO_NON_NOTO)));
		EsitoCaricamento esito = this.caricamentoService.esegui(operazione, tracciato);
		registro.registra(operazione, esito);
		risultati.put(linea, esito.getStato() == StatoOperazione.ESEGUITO_OK ? Risultato.RIUSCITA
				: esito.isIncerto() ? Risultato.INCERTA : Risultato.FALLITA);
	}

	/** Il motivo per cui l'operazione non e' eseguita, se una delle operazioni da cui dipende non e' riuscita. */
	private static String motivoNonEseguita(List<Long> da, Map<Long, Risultato> risultati,
			Map<Long, OperazioneTracciatoV3> perLinea) {
		for (Long linea : da) {
			Risultato risultato = risultati.get(linea);
			if (risultato == Risultato.RIUSCITA) {
				continue;
			}
			String id = perLinea.get(linea).getId();
			return risultato == Risultato.INCERTA
					? "Non eseguita: l'operazione [" + id + "] da cui dipende ha esito incerto"
					: "Non eseguita: l'operazione [" + id + "] da cui dipende non e' riuscita";
		}
		return null;
	}

	/** Risultato delle linee che hanno gia' un esito registrato, per la ripartenza. */
	private Map<Long, Risultato> registrate(Long idTracciato) {
		Map<Long, Risultato> registrate = new HashMap<>();
		for (Object[] riga : this.operazioneRepository.findEsitiLinee(idTracciato)) {
			String dettaglio = (String) riga[2];
			registrate.put(((Number) riga[0]).longValue(), riga[1] == StatoOperazione.ESEGUITO_OK ? Risultato.RIUSCITA
					: dettaglio != null && (dettaglio.startsWith("Esito incerto") || dettaglio.startsWith("Esito non noto")
							|| dettaglio.startsWith("Errore imprevisto")) ? Risultato.INCERTA : Risultato.FALLITA);
		}
		return registrate;
	}

	private void aggiornaContatori(Long idTracciato, TracciatoPendenza beanDati) {
		long riuscite = conta(idTracciato, StatoOperazione.ESEGUITO_OK);
		long fallite = conta(idTracciato, StatoOperazione.ESEGUITO_KO);
		beanDati.setNumAddOk(riuscite);
		beanDati.setNumAddKo(fallite);
		beanDati.setLineaElaborazioneAdd(riuscite + fallite);
		beanDati.setNumDelTotali(0);
		beanDati.setNumDelOk(0);
		beanDati.setNumDelKo(0);
		beanDati.setLineaElaborazioneDel(0);
		beanDati.setDescrizioneStepElaborazione(this.operazioneRepository
				.findFirstByIdTracciatoAndStatoOrderByLineaElaborazioneDesc(idTracciato, StatoOperazione.ESEGUITO_KO)
				.map(Operazione::getDettaglioEsito)
				.orElse(null));
		beanDati.setDataUltimoAggiornamento(new Date());
	}

	/** Operazioni del tracciato con l'esito indicato, qualunque sia il tipo, compreso quello non valido. */
	private long conta(Long idTracciato, StatoOperazione stato) {
		long totale = this.operazioneRepository.countByIdTracciatoAndTipoOperazioneAndStato(idTracciato,
				TipoOperazione.N_V, stato);
		for (TipoOperazione tipo : TIPI) {
			totale += this.operazioneRepository.countByIdTracciatoAndTipoOperazioneAndStato(idTracciato, tipo, stato);
		}
		return totale;
	}
}
