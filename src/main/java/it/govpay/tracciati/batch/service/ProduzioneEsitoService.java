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

import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import it.govpay.tracciati.batch.dto.EsitoCsvTemplate;
import it.govpay.tracciati.batch.dto.EsitoOperazionePendenza;
import it.govpay.tracciati.batch.dto.EsitoTracciatoPendenze;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.stampe.PianificazioneStampe;
import it.govpay.tracciati.batch.step.caricamento.VersioneTracciato;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Produzione dell'esito dell'elaborazione di un tracciato, a partire dalle {@link Operazione}
 * registrate. Formato JSON ({@link EsitoTracciatoPendenze}, con l'esito registrato in
 * {@code dati_risposta}) o CSV (template FreeMarker di risposta).
 * Imposta {@code raw_esito} e {@code file_name_esito} sul tracciato.
 *
 * <p>Nel CSV ogni operazione e' scritta come la produce il template; se il template fallisce, la
 * riga riporta che la scrittura dell'esito non e' riuscita.</p>
 */
@Service
public class ProduzioneEsitoService {

	private static final int PAGE_SIZE = 500;
	private static final Logger log = LoggerFactory.getLogger(ProduzioneEsitoService.class);

	private final OperazioneRepository operazioneRepository;
	private final ObjectMapper objectMapper;
	private final TrasformazioneCsvService trasformazioneCsvService;
	private final VariabiliEsitoCsv variabiliEsitoCsv;
	private final PianificazioneStampe pianificazioneStampe;

	public ProduzioneEsitoService(OperazioneRepository operazioneRepository, ObjectMapper objectMapper,
			TrasformazioneCsvService trasformazioneCsvService, VariabiliEsitoCsv variabiliEsitoCsv,
			PianificazioneStampe pianificazioneStampe) {
		this.variabiliEsitoCsv = variabiliEsitoCsv;
		this.pianificazioneStampe = pianificazioneStampe;
		this.operazioneRepository = operazioneRepository;
		this.objectMapper = objectMapper;
		this.trasformazioneCsvService = trasformazioneCsvService;
	}

	/**
	 * Produce l'esito del tracciato e lo imposta su {@code raw_esito}/{@code file_name_esito}.
	 *
	 * @param tracciato   tracciato elaborato
	 * @param templateCsv template CSV di risposta (necessario solo per formato CSV, altrimenti null)
	 */
	public void produciEsito(Tracciato tracciato, EsitoCsvTemplate templateCsv) {
		byte[] raw;
		switch (tracciato.getFormato()) {
		case JSON:
			raw = esitoJson(tracciato);
			break;
		case CSV:
			raw = esitoCsv(tracciato, templateCsv);
			break;
		case XML:
		default:
			throw new UnsupportedOperationException("Formato esito non supportato: " + tracciato.getFormato());
		}
		tracciato.setRawEsito(raw);
		tracciato.setFileNameEsito(MessageFormat.format("esito_{0}", tracciato.getFileNameRichiesta()));
	}

	private byte[] esitoJson(Tracciato tracciato) {
		if (VersioneTracciato.di(tracciato, this.objectMapper) == VersioneTracciato.V3) {
			return esitoV3(tracciato);
		}
		EsitoTracciatoPendenze esito = new EsitoTracciatoPendenze();
		esito.setIdTracciato(tracciato.getFileNameRichiesta());
		List<EsitoOperazionePendenza> inserimenti = new ArrayList<>();
		List<EsitoOperazionePendenza> annullamenti = new ArrayList<>();
		forEachOperazione(tracciato.getId(), op -> {
			EsitoOperazionePendenza e = leggiEsito(op);
			if (op.getTipoOperazione() == TipoOperazione.DEL) {
				annullamenti.add(e);
			} else if (op.getTipoOperazione() == TipoOperazione.ADD) {
				inserimenti.add(e);
			}
		});
		esito.setInserimenti(inserimenti);
		esito.setAnnullamenti(annullamenti);
		return this.objectMapper.writer()
				.with(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
				.writeValueAsBytes(esito);
	}

	/**
	 * Esito di un tracciato v3: {@code {idTracciato, versione, operazioni}}, con un elemento per
	 * operazione, nell'ordine del file, come registrato in {@code dati_risposta}.
	 */
	private byte[] esitoV3(Tracciato tracciato) {
		ObjectNode esito = this.objectMapper.createObjectNode();
		esito.put("idTracciato", tracciato.getFileNameRichiesta());
		esito.put("versione", 3);
		ArrayNode operazioni = esito.putArray("operazioni");
		ObjectReader lettore = this.objectMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
		forEachOperazione(tracciato.getId(), op -> operazioni.add(lettore.readTree(op.getDatiRisposta())));
		return this.objectMapper.writer()
				.with(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
				.writeValueAsBytes(esito);
	}

	private byte[] esitoCsv(Tracciato tracciato, EsitoCsvTemplate templateCsv) {
		if (templateCsv == null) {
			throw new IllegalArgumentException("Template CSV di risposta non fornito per il tracciato " + tracciato.getId());
		}
		StringBuilder sb = new StringBuilder();
		String header = templateCsv.headerRisposta();
		sb.append(header);
		if (!header.endsWith("\n")) {
			sb.append('\n');
		}
		Map<Long, String> documenti = this.pianificazioneStampe.pianifica(tracciato.getId()).documenti();
		forEachOperazione(tracciato.getId(),
				op -> sb.append(rigaCsv(tracciato, templateCsv, op, documenti.get(op.getLineaElaborazione()))));
		return sb.toString().getBytes(StandardCharsets.UTF_8);
	}

	private String rigaCsv(Tracciato tracciato, EsitoCsvTemplate templateCsv, Operazione op, String documento) {
		EsitoOperazionePendenza esito = leggiEsito(op);
		Map<String, Object> variabili = new HashMap<>();
		variabili.put("headerRisposta", templateCsv.headerRisposta());
		this.variabiliEsitoCsv.aggiungi(variabili, tracciato, esito, documento);
		variabili.put("esitoOperazione", op.getStato().name());
		if (esito.getDescrizioneEsito() != null) {
			variabili.put("descrizioneEsitoOperazione", esito.getDescrizioneEsito());
		}
		variabili.put("tipoOperazione", op.getTipoOperazione().name());
		try {
			return this.trasformazioneCsvService.applica("csvRisposta", templateCsv.templateRispostaBase64(), variabili);
		} catch (IllegalStateException e) {
			log.warn("Tracciato {}, linea {}: {}", tracciato.getId(), op.getLineaElaborazione(), e.getMessage());
			return MessageFormat.format(
					"Pendenza [IdA2A:{0}, Id:{1}] con esito ''{2}'': scrittura dell''esito sul file csv conclusa con errore.\n",
					Objects.toString(esito.getIdA2A(), "-"), Objects.toString(esito.getIdPendenza(), "-"),
					op.getStato());
		}
	}

	private EsitoOperazionePendenza leggiEsito(Operazione op) {
		return this.objectMapper.readerFor(EsitoOperazionePendenza.class)
				.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
				.readValue(op.getDatiRisposta());
	}

	private void forEachOperazione(Long idTracciato, Consumer<Operazione> consumer) {
		int pagina = 0;
		List<Operazione> operazioni;
		do {
			operazioni = this.operazioneRepository.findByIdTracciatoOrderByLineaElaborazioneAsc(idTracciato,
					PageRequest.of(pagina, PAGE_SIZE));
			operazioni.forEach(consumer);
			pagina++;
		} while (operazioni.size() == PAGE_SIZE);
	}
}
