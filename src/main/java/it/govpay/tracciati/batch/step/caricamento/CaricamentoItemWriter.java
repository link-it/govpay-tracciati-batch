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

import java.nio.charset.StandardCharsets;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;

import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiSenzaRispostaException;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.service.CaricamentoService;

/**
 * Writer del caricamento: per ogni riga esegue l'inserimento o l'annullamento della pendenza
 * (delegato a {@link CaricamentoService}) e registra subito la relativa {@link Operazione}
 * (una per {@code (idTracciato, linea)}).
 *
 * <p>Prima dell'esecuzione l'operazione e' registrata con esito negativo
 * {@value #ESITO_NON_NOTO}, poi aggiornata con l'esito ottenuto: una riga interrotta non viene
 * eseguita di nuovo. Qualsiasi errore nell'esecuzione e' l'esito negativo della riga.</p>
 */
public class CaricamentoItemWriter implements ItemWriter<RigaTracciato> {

	static final String ESITO_NON_NOTO =
			"Esito non noto, l'operazione potrebbe essere stata eseguita: elaborazione interrotta";

	private static final Logger log = LoggerFactory.getLogger(CaricamentoItemWriter.class);

	private static final int MAX_DETTAGLIO = 255;

	private final CaricamentoService caricamentoService;
	private final OperazioneRepository operazioneRepository;

	private Tracciato tracciato;

	public CaricamentoItemWriter(CaricamentoService caricamentoService, OperazioneRepository operazioneRepository) {
		this.caricamentoService = caricamentoService;
		this.operazioneRepository = operazioneRepository;
	}

	/** Associa il tracciato corrente. */
	public void bind(Tracciato tracciato) {
		this.tracciato = tracciato;
	}

	@Override
	public void write(Chunk<? extends RigaTracciato> chunk) {
		for (RigaTracciato riga : chunk) {
			if (riga.isValida()) {
				salvaOperazione(riga, EsitoCaricamento.ko(ESITO_NON_NOTO));
			}
			salvaOperazione(riga, elabora(riga));
		}
	}

	private EsitoCaricamento elabora(RigaTracciato riga) {
		if (!riga.isValida()) {
			return EsitoCaricamento.ko(riga.getErrore());
		}
		try {
			if (riga.getTipoOperazione() == TipoOperazione.ADD) {
				return this.caricamentoService.caricaPendenza(riga.getPendenza(), this.tracciato);
			}
			return this.caricamentoService.annullaPendenza(riga.getAnnullamento(), this.tracciato);
		} catch (PendenzeApiSenzaRispostaException e) {
			log.warn("Tracciato {}, linea {}: {}", this.tracciato.getId(), riga.getLinea(), e.getMessage());
			return EsitoCaricamento.ko(e.getMessage());
		} catch (RuntimeException e) {
			log.error("Tracciato {}, linea {}: errore imprevisto", this.tracciato.getId(), riga.getLinea(), e);
			return EsitoCaricamento.ko("Errore imprevisto, l'operazione potrebbe essere stata eseguita: " + e.getMessage());
		}
	}

	private void salvaOperazione(RigaTracciato riga, EsitoCaricamento esito) {
		Operazione operazione = this.operazioneRepository
				.findByIdTracciatoAndLineaElaborazione(this.tracciato.getId(), riga.getLinea())
				.orElseGet(Operazione::new);

		operazione.setIdTracciato(this.tracciato.getId());
		operazione.setLineaElaborazione(riga.getLinea());
		operazione.setTipoOperazione(riga.getTipoOperazione());
		operazione.setStato(esito.getStato());
		operazione.setCodDominio(this.tracciato.getCodDominio());
		if (riga.getJsonRichiesta() != null) {
			operazione.setDatiRichiesta(riga.getJsonRichiesta().getBytes(StandardCharsets.UTF_8));
		}
		operazione.setDatiRisposta(esito.getDatiRisposta());
		operazione.setDettaglioEsito(tronca(esito.getDettaglioEsito()));
		operazione.setCodVersamentoEnte(risolviCodVersamentoEnte(riga, esito));
		operazione.setIdApplicazione(esito.getIdApplicazione());
		operazione.setIdVersamento(esito.getIdVersamento());
		operazione.setIdStampa(esito.getIdStampa());
		operazione.setIuv(esito.getIuv());

		this.operazioneRepository.save(operazione);
	}

	private String risolviCodVersamentoEnte(RigaTracciato riga, EsitoCaricamento esito) {
		if (esito.getCodVersamentoEnte() != null) {
			return esito.getCodVersamentoEnte();
		}
		if (riga.getPendenza() != null) {
			return riga.getPendenza().path("idPendenza").asString(null);
		}
		if (riga.getAnnullamento() != null) {
			return riga.getAnnullamento().getIdPendenza();
		}
		return null;
	}

	private String tronca(String dettaglio) {
		if (dettaglio == null) {
			return null;
		}
		return dettaglio.length() > MAX_DETTAGLIO ? dettaglio.substring(0, MAX_DETTAGLIO) : dettaglio;
	}
}
