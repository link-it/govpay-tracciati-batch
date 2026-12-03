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

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.config.BatchProperties;
import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiNonDisponibileException;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.service.CaricamentoService;

/**
 * Esegue le righe di un tracciato: prima tutti gli inserimenti, poi gli annullamenti. Le righe
 * che hanno gia' un esito sono saltate. Le sequenze di righe dipendenti
 * ({@link SequenzeRighe}) sono distribuite in lotti paralleli.
 *
 * <p>Se le API non sono disponibili l'esecuzione si interrompe: le righe senza esito restano da
 * elaborare. Al termine, o all'interruzione, i contatori del {@code bean_dati} sono ricalcolati
 * dalle operazioni registrate.</p>
 */
@Component
public class EsecuzioneCaricamento {

	private static final Logger log = LoggerFactory.getLogger(EsecuzioneCaricamento.class);

	private final CaricamentoItemProcessor processor;
	private final CaricamentoService caricamentoService;
	private final OperazioneRepository operazioneRepository;
	private final BatchProperties batchProperties;

	public EsecuzioneCaricamento(CaricamentoItemProcessor processor, CaricamentoService caricamentoService,
			OperazioneRepository operazioneRepository, BatchProperties batchProperties) {
		this.processor = processor;
		this.caricamentoService = caricamentoService;
		this.operazioneRepository = operazioneRepository;
		this.batchProperties = batchProperties;
	}

	/** @return {@code true} se tutte le righe hanno un esito, {@code false} se il caricamento e' sospeso */
	public boolean esegui(Tracciato tracciato, TracciatoPendenza beanDati, List<RigaTracciato> righe,
			AsyncTaskExecutor executor) {
		CaricamentoItemWriter writer = new CaricamentoItemWriter(this.caricamentoService, this.operazioneRepository);
		writer.bind(tracciato);
		Set<Long> elaborate = this.operazioneRepository.findLineeElaborate(tracciato.getId());
		AtomicReference<PendenzeApiNonDisponibileException> sospensione = new AtomicReference<>();

		for (TipoOperazione tipo : List.of(TipoOperazione.ADD, TipoOperazione.DEL)) {
			List<RigaTracciato> daElaborare = righe.stream()
					.filter(riga -> riga.getTipoOperazione() == tipo && !elaborate.contains(riga.getLinea()))
					.toList();
			eseguiInParallelo(SequenzeRighe.di(daElaborare), writer, executor, sospensione);
			if (sospensione.get() != null) {
				break;
			}
		}

		aggiornaContatori(tracciato.getId(), beanDati);
		if (sospensione.get() != null) {
			log.warn("Caricamento del tracciato {} sospeso, sara' ripreso: {}", tracciato.getId(),
					sospensione.get().getMessage());
			beanDati.setDescrizioneStepElaborazione(sospensione.get().getMessage());
			return false;
		}
		return true;
	}

	private void eseguiInParallelo(List<List<RigaTracciato>> sequenze, CaricamentoItemWriter writer,
			AsyncTaskExecutor executor, AtomicReference<PendenzeApiNonDisponibileException> sospensione) {
		int dimensione = this.batchProperties.getCaricamentoChunkSize();
		List<CompletableFuture<Void>> futures = new ArrayList<>();
		List<RigaTracciato> lotto = new ArrayList<>();
		for (int i = 0; i < sequenze.size(); i++) {
			lotto.addAll(sequenze.get(i));
			if (lotto.size() >= dimensione || i == sequenze.size() - 1) {
				List<RigaTracciato> righe = lotto;
				futures.add(CompletableFuture.runAsync(() -> eseguiLotto(righe, writer, sospensione), executor));
				lotto = new ArrayList<>();
			}
		}
		// si attende la fine di tutti i lotti anche se uno fallisce
		try {
			CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
		} catch (CompletionException e) {
			if (e.getCause() instanceof RuntimeException causa) {
				throw causa;
			}
			throw e;
		}
	}

	private void eseguiLotto(List<RigaTracciato> righe, CaricamentoItemWriter writer,
			AtomicReference<PendenzeApiNonDisponibileException> sospensione) {
		for (RigaTracciato riga : righe) {
			if (sospensione.get() != null) {
				return;
			}
			try {
				writer.write(new Chunk<>(List.of(this.processor.process(riga))));
			} catch (PendenzeApiNonDisponibileException e) {
				sospensione.compareAndSet(null, e);
				return;
			}
		}
	}

	private void aggiornaContatori(Long idTracciato, TracciatoPendenza beanDati) {
		beanDati.setNumAddOk(conta(idTracciato, TipoOperazione.ADD, StatoOperazione.ESEGUITO_OK));
		beanDati.setNumAddKo(conta(idTracciato, TipoOperazione.ADD, StatoOperazione.ESEGUITO_KO));
		beanDati.setNumDelOk(conta(idTracciato, TipoOperazione.DEL, StatoOperazione.ESEGUITO_OK));
		beanDati.setNumDelKo(conta(idTracciato, TipoOperazione.DEL, StatoOperazione.ESEGUITO_KO));
		beanDati.setLineaElaborazioneAdd(beanDati.getNumAddOk() + beanDati.getNumAddKo());
		beanDati.setLineaElaborazioneDel(beanDati.getNumDelOk() + beanDati.getNumDelKo());
		beanDati.setDescrizioneStepElaborazione(this.operazioneRepository
				.findFirstByIdTracciatoAndStatoOrderByLineaElaborazioneDesc(idTracciato, StatoOperazione.ESEGUITO_KO)
				.map(Operazione::getDettaglioEsito)
				.orElse(null));
		beanDati.setDataUltimoAggiornamento(new Date());
	}

	private long conta(Long idTracciato, TipoOperazione tipo, StatoOperazione stato) {
		return this.operazioneRepository.countByIdTracciatoAndTipoOperazioneAndStato(idTracciato, tipo, stato);
	}
}
