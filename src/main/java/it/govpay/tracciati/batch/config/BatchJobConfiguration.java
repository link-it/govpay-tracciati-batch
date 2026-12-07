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
package it.govpay.tracciati.batch.config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

import it.govpay.tracciati.batch.Costanti;
import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.dto.RisultatoStampa;
import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.FormatoTracciato;
import it.govpay.tracciati.batch.entity.StatoElaborazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.listener.BatchExecutionRecapListener;
import it.govpay.tracciati.batch.repository.TracciatoRepository;
import it.govpay.tracciati.batch.service.FinalizzazioneTracciatoService;
import it.govpay.tracciati.batch.service.ProduzioneEsitoService;
import it.govpay.tracciati.batch.service.OperatoreTracciato;
import it.govpay.tracciati.batch.stampe.PianificazioneStampe;
import it.govpay.tracciati.batch.stampe.PianificazioneStampeV3;
import it.govpay.tracciati.batch.stampe.PianoStampe;
import it.govpay.tracciati.batch.stampe.RichiestaAvviso;
import it.govpay.tracciati.batch.stampe.StampaAvvisoService;
import it.govpay.tracciati.batch.stampe.ZipStampeBuilder;
import it.govpay.tracciati.batch.stampe.ZipStampeStore;
import it.govpay.tracciati.batch.step.caricamento.EsecuzioneCaricamento;
import it.govpay.tracciati.batch.step.caricamento.EsecuzioneCaricamentoV3;
import it.govpay.tracciati.batch.step.caricamento.TracciatoV3Reader;
import it.govpay.tracciati.batch.step.caricamento.VersioneTracciato;
import it.govpay.tracciati.batch.step.caricamento.JsonTracciatoItemReader;
import it.govpay.tracciati.batch.dto.EsitoCsvTemplate;
import it.govpay.tracciati.batch.dto.TemplateCsv;
import it.govpay.tracciati.batch.service.RisoluzioneTemplateCsv;
import it.govpay.tracciati.batch.service.TrasformazioneCsvService;
import it.govpay.tracciati.batch.step.caricamento.CsvTracciatoItemReader;
import tools.jackson.databind.ObjectMapper;

/**
 * Configurazione del job Spring Batch di elaborazione dei tracciati di caricamento pendenze,
 * con gli step reali. Un'esecuzione elabora un tracciato (individuato dal contesto
 * {@link ElaborazioneTracciatoContext}) attraversando le fasi con guardie di stato che ne
 * consentono anche la ripresa (COMPLETATO / IN_STAMPA):
 * <ol>
 *   <li>{@code caricamentoPendenzeStep} — caricamento in lotti paralleli, solo se stato ELABORAZIONE;</li>
 *   <li>{@code produzioneEsitoStep} — genera l'esito;</li>
 *   <li>{@code completaCaricamentoStep} — CARICAMENTO_OK/KO e transizione IN_STAMPA/COMPLETATO;</li>
 *   <li>{@code stampaAvvisiStep} — produzione avvisi in lotti paralleli, solo se IN_STAMPA e stampaAvvisi;</li>
 *   <li>{@code finalizzazioneStep} — COMPLETATO al termine della stampa.</li>
 * </ol>
 *
 * <p>Caricamento e stampa parallelizzano per lotti su pool dedicati, con dimensione lotto e pool
 * configurabili da properties ({@code govpay.batch.caricamento.*} / {@code govpay.batch.stampe.*}),
 * con la stessa semantica della procedura legacy.</p>
 *
 * <p>Lo ZIP degli avvisi è scritto in streaming su {@code tracciati.zip_stampe} (Large Object su
 * PostgreSQL, Blob sugli altri database) tramite {@link ZipStampeStore}, senza materializzare
 * l'archivio in memoria.</p>
 */
@Configuration
public class BatchJobConfiguration {

	private static final Logger log = LoggerFactory.getLogger(BatchJobConfiguration.class);
	private static final int PAGE_SIZE_STAMPE = 500;

	private final JobRepository jobRepository;
	private final PlatformTransactionManager transactionManager;
	private final BatchProperties batchProperties;

	public BatchJobConfiguration(JobRepository jobRepository, PlatformTransactionManager transactionManager,
			BatchProperties batchProperties) {
		this.jobRepository = jobRepository;
		this.transactionManager = transactionManager;
		this.batchProperties = batchProperties;
	}

	@Bean(name = Costanti.ELABORAZIONE_TRACCIATI_PENDENZE_JOB_NAME)
	public Job elaborazioneTracciatiPendenzeJob(
			Step caricamentoPendenzeStep,
			Step produzioneEsitoStep,
			Step completaCaricamentoStep,
			Step stampaAvvisiStep,
			Step finalizzazioneStep,
			BatchExecutionRecapListener batchExecutionRecapListener) {
		return new JobBuilder(Costanti.ELABORAZIONE_TRACCIATI_PENDENZE_JOB_NAME, this.jobRepository)
				.listener(batchExecutionRecapListener)
				.start(caricamentoPendenzeStep)
				.next(produzioneEsitoStep)
				.next(completaCaricamentoStep)
				.next(stampaAvvisiStep)
				.next(finalizzazioneStep)
				.build();
	}

	// ── Step 1: caricamento pendenze (tasklet con lotti paralleli) ───────────

	@Bean
	public Step caricamentoPendenzeStep(ElaborazioneTracciatoContext context, ObjectMapper objectMapper,
			EsecuzioneCaricamento esecuzioneCaricamento, EsecuzioneCaricamentoV3 esecuzioneCaricamentoV3,
			SimpleAsyncTaskExecutor caricamentoTaskExecutor,
			RisoluzioneTemplateCsv risoluzioneTemplateCsv, TrasformazioneCsvService trasformazioneCsvService) {
		Tasklet tasklet = (contribution, chunkContext) -> {
			if (context.isPresente() && context.getTracciato().getStato() == StatoElaborazione.ELABORAZIONE) {
				if (versione(context.getTracciato(), objectMapper) == VersioneTracciato.V3) {
					esecuzioneCaricamentoV3.esegui(context.getTracciato(), context.getBeanDati(),
							new TracciatoV3Reader(objectMapper).leggi(context.getTracciato()),
							caricamentoTaskExecutor);
					return RepeatStatus.FINISHED;
				}
				List<RigaTracciato> righe = context.getTracciato().getFormato() == FormatoTracciato.CSV
						? righeCsv(context, new CsvTracciatoItemReader(objectMapper, trasformazioneCsvService),
								risoluzioneTemplateCsv)
						: righeJson(context, new JsonTracciatoItemReader(objectMapper));
				esecuzioneCaricamento.esegui(context.getTracciato(), context.getBeanDati(), righe,
						caricamentoTaskExecutor);
			}
			return RepeatStatus.FINISHED;
		};
		return new StepBuilder("caricamentoPendenzeStep", this.jobRepository)
				.tasklet(tasklet, this.transactionManager).build();
	}

	/** Versione dichiarata nel contenuto di un tracciato JSON; rifiuta il tracciato se non e' supportata. */
	private static VersioneTracciato versione(Tracciato tracciato, ObjectMapper objectMapper) {
		return tracciato.getFormato() == FormatoTracciato.JSON
				? VersioneTracciato.di(objectMapper.readTree(tracciato.getRawRichiesta()))
				: VersioneTracciato.V2;
	}

	private static List<RigaTracciato> righeJson(ElaborazioneTracciatoContext context, JsonTracciatoItemReader reader) {
		reader.bind(context.getTracciato(), context.getBeanDati());
		List<RigaTracciato> righe = new ArrayList<>();
		RigaTracciato riga;
		while ((riga = reader.read()) != null) {
			righe.add(riga);
		}
		return righe;
	}

	private static List<RigaTracciato> righeCsv(ElaborazioneTracciatoContext context, CsvTracciatoItemReader reader,
			RisoluzioneTemplateCsv risoluzioneTemplateCsv) {
		reader.bind(context.getTracciato(), context.getBeanDati(),
				risoluzioneTemplateCsv.risolvi(context.getTracciato()).richiesta());
		List<RigaTracciato> righe = new ArrayList<>();
		RigaTracciato riga;
		while ((riga = reader.read()) != null) {
			righe.add(riga);
		}
		return righe;
	}

	// ── Step 2: produzione esito ────────────────────────────────────────────

	@Bean
	public Step produzioneEsitoStep(ElaborazioneTracciatoContext context, ProduzioneEsitoService produzioneEsitoService,
			TracciatoRepository tracciatoRepository, RisoluzioneTemplateCsv risoluzioneTemplateCsv) {
		Tasklet tasklet = (contribution, chunkContext) -> {
			if (context.isPresente() && context.getTracciato().getStato() == StatoElaborazione.ELABORAZIONE) {
				Tracciato tracciato = context.getTracciato();
				produzioneEsitoService.produciEsito(tracciato, templateRisposta(tracciato, risoluzioneTemplateCsv));
				tracciatoRepository.save(tracciato);
			}
			return RepeatStatus.FINISHED;
		};
		return new StepBuilder("produzioneEsitoStep", this.jobRepository)
				.tasklet(tasklet, this.transactionManager).build();
	}

	private static EsitoCsvTemplate templateRisposta(Tracciato tracciato, RisoluzioneTemplateCsv risoluzione) {
		if (tracciato.getFormato() != FormatoTracciato.CSV) {
			return null;
		}
		TemplateCsv template = risoluzione.risolvi(tracciato);
		return new EsitoCsvTemplate(template.intestazione(), template.risposta());
	}

	// ── Step 3: chiusura caricamento (stato dettaglio + IN_STAMPA/COMPLETATO) ─

	@Bean
	public Step completaCaricamentoStep(ElaborazioneTracciatoContext context,
			FinalizzazioneTracciatoService finalizzazioneService) {
		Tasklet tasklet = (contribution, chunkContext) -> {
			if (context.isPresente() && context.getTracciato().getStato() == StatoElaborazione.ELABORAZIONE) {
				finalizzazioneService.completaCaricamento(context.getTracciato(), context.getBeanDati());
			}
			return RepeatStatus.FINISHED;
		};
		return new StepBuilder("completaCaricamentoStep", this.jobRepository)
				.tasklet(tasklet, this.transactionManager).build();
	}

	// ── Step 4: stampa avvisi (solo IN_STAMPA + stampaAvvisi) ────────────────

	@Bean
	public Step stampaAvvisiStep(ElaborazioneTracciatoContext context, StampaAvvisoService stampaAvvisoService,
			PianificazioneStampe pianificazioneStampe, PianificazioneStampeV3 pianificazioneStampeV3,
			OperatoreTracciato operatoreTracciato, ObjectMapper objectMapper,
			SimpleAsyncTaskExecutor stampeTaskExecutor, ZipStampeStore zipStampeStore) {
		Tasklet tasklet = (contribution, chunkContext) -> {
			if (context.isPresente() && context.getTracciato().getStato() == StatoElaborazione.IN_STAMPA
					&& context.getBeanDati().isStampaAvvisi()) {
				boolean v3 = VersioneTracciato.di(context.getTracciato(), objectMapper) == VersioneTracciato.V3;
				PianoStampe piano = v3 ? pianificazioneStampeV3.pianifica(context.getTracciato())
						: pianificazioneStampe.pianifica(context.getTracciato().getId());
				String operatore = operatoreTracciato.principal(context.getTracciato());
				eseguiStampe(context, piano, richiesta -> stampaAvvisoService.stampa(richiesta, operatore),
						stampeTaskExecutor, zipStampeStore);
				if (v3) {
					context.getBeanDati().setNumStampeTotali(
							context.getBeanDati().getNumStampeOk() + context.getBeanDati().getNumStampeKo());
				}
			}
			return RepeatStatus.FINISHED;
		};
		return new StepBuilder("stampaAvvisiStep", this.jobRepository)
				.tasklet(tasklet, this.transactionManager).build();
	}

	/**
	 * Produce gli avvisi e li aggrega nello ZIP, che viene scritto direttamente sulla colonna
	 * {@code tracciati.zip_stampe} senza copia in memoria (come nella procedura legacy). Le stampe
	 * sono contate per pendenza; quelle senza numero avviso sono contate come riuscite.
	 */
	private void eseguiStampe(ElaborazioneTracciatoContext context, PianoStampe piano,
			Function<RichiestaAvviso, RisultatoStampa> stampa, SimpleAsyncTaskExecutor stampeTaskExecutor,
			ZipStampeStore zipStampeStore) {
		Tracciato tracciato = context.getTracciato();
		TracciatoPendenza beanDati = context.getBeanDati();
		AtomicLong ok = new AtomicLong(piano.senzaAvviso());
		AtomicLong ko = new AtomicLong(piano.nonTrovate());
		AtomicInteger avvisiNelloZip = new AtomicInteger();

		long byteScritti = zipStampeStore.scrivi(tracciato.getId(), destinazione -> {
			ZipStampeBuilder zipBuilder = new ZipStampeBuilder(destinazione);
			aggregaStampe(piano.richieste(), zipBuilder, stampa, stampeTaskExecutor, ok, ko);
			zipBuilder.chiudi();
			avvisiNelloZip.set(zipBuilder.getNumeroPdf());
		});

		beanDati.setNumStampeOk(ok.get());
		beanDati.setNumStampeKo(ko.get());
		log.info("Stampe tracciato {}: {} ok, {} ko, {} avvisi nello ZIP salvato su zip_stampe ({} byte)",
				tracciato.getId(), ok.get(), ko.get(), avvisiNelloZip.get(), byteScritti);
	}

	/**
	 * Produce i PDF in parallelo (lotti da {@code stampeChunkSize} sul pool stampe) e li aggiunge allo
	 * ZIP in modo sequenziale (lo ZIP non è thread-safe), come nella procedura legacy.
	 */
	private void aggregaStampe(List<RichiestaAvviso> richieste, ZipStampeBuilder zipBuilder,
			Function<RichiestaAvviso, RisultatoStampa> stampa, SimpleAsyncTaskExecutor stampeTaskExecutor,
			AtomicLong ok, AtomicLong ko) throws IOException {
		int lotto = this.batchProperties.getStampeChunkSize();
		for (int inizio = 0; inizio < richieste.size(); inizio += PAGE_SIZE_STAMPE) {
			List<RichiestaAvviso> pagina = richieste.subList(inizio,
					Math.min(inizio + PAGE_SIZE_STAMPE, richieste.size()));

			// produzione PDF in parallelo per lotti
			List<CompletableFuture<List<RisultatoStampa>>> futures = new ArrayList<>();
			for (int i = 0; i < pagina.size(); i += lotto) {
				List<RichiestaAvviso> sottoInsieme = List.copyOf(pagina.subList(i, Math.min(i + lotto, pagina.size())));
				futures.add(CompletableFuture.supplyAsync(() -> sottoInsieme.stream().map(stampa).toList(),
						stampeTaskExecutor));
			}
			// aggregazione sequenziale nello ZIP
			int posizione = 0;
			for (CompletableFuture<List<RisultatoStampa>> future : futures) {
				for (RisultatoStampa risultato : future.join()) {
					int pendenze = pagina.get(posizione++).pendenze();
					(risultato.ok() ? ok : ko).addAndGet(pendenze);
					zipBuilder.aggiungi(risultato);
				}
			}
		}
	}

	// ── Step 5: finalizzazione (COMPLETATO dopo la stampa) ───────────────────

	@Bean
	public Step finalizzazioneStep(ElaborazioneTracciatoContext context,
			FinalizzazioneTracciatoService finalizzazioneService) {
		Tasklet tasklet = (contribution, chunkContext) -> {
			if (context.isPresente() && context.getTracciato().getStato() == StatoElaborazione.IN_STAMPA) {
				finalizzazioneService.completaStampa(context.getTracciato(), context.getBeanDati());
			}
			return RepeatStatus.FINISHED;
		};
		return new StepBuilder("finalizzazioneStep", this.jobRepository)
				.tasklet(tasklet, this.transactionManager).build();
	}
}
