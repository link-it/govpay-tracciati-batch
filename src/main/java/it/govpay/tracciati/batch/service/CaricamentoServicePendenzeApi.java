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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Service;

import it.govpay.tracciati.batch.dto.AnnullamentoPendenza;
import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.FaultEsito;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import it.govpay.tracciati.batch.repository.ApplicazioneAnagraficaRepository;
import it.govpay.tracciati.batch.repository.DominioAnagraficaRepository;
import it.govpay.tracciati.batch.repository.RiferimentoVersamento;
import it.govpay.tracciati.batch.repository.VersamentoRepository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Caricamento tramite le API v2 di {@code govpay-pendenze-api}. Il database e' usato in sola
 * lettura.
 */
@Service
public class CaricamentoServicePendenzeApi implements CaricamentoService {

	/** Campi della riga che non fanno parte del corpo della richiesta v2. */
	private static final List<String> CAMPI_NON_INVIATI = List.of("idA2A", "idPendenza", "nome", "dataCaricamento");

	/** Campi dell'avviso riportati nell'esito di un inserimento riuscito, nell'ordine dell'esito. */
	private static final List<String> CAMPI_AVVISO = List.of("stato", "importo", "idDominio", "numeroAvviso",
			"dataValidita", "dataScadenza", "descrizione", "tassonomiaAvviso", "qrcode", "barcode",
			"numeroDocumento");

	private static final Map<String, String> STATI_AVVISO = Map.of("NON_ESEGUITA", "Non pagato",
			"SCADUTA", "Scaduto", "ANNULLATA", "Annullato", "DUPLICATA", "Pagato");

	private final PendenzeApiClient client;
	private final ObjectMapper objectMapper;
	private final ApplicazioneAnagraficaRepository applicazioneRepository;
	private final DominioAnagraficaRepository dominioRepository;
	private final VersamentoRepository versamentoRepository;
	private final OperatoreTracciato operatore;
	private final CompletamentoPendenza completamento;

	public CaricamentoServicePendenzeApi(PendenzeApiClient client, ObjectMapper objectMapper,
			ApplicazioneAnagraficaRepository applicazioneRepository, DominioAnagraficaRepository dominioRepository,
			VersamentoRepository versamentoRepository, OperatoreTracciato operatore,
			CompletamentoPendenza completamento) {
		this.client = client;
		this.objectMapper = objectMapper;
		this.applicazioneRepository = applicazioneRepository;
		this.dominioRepository = dominioRepository;
		this.versamentoRepository = versamentoRepository;
		this.operatore = operatore;
		this.completamento = completamento;
	}

	@Override
	public EsitoCaricamento caricaPendenza(ObjectNode pendenza, Tracciato tracciato) {
		String idA2A = pendenza.path("idA2A").asString();
		String idPendenza = pendenza.path("idPendenza").asString();
		ObjectNode corpo = pendenza.deepCopy();
		corpo.remove(CAMPI_NON_INVIATI);
		this.completamento.completa(corpo);

		RispostaPendenze risposta = this.client.put(idA2A, idPendenza, corpo, this.operatore.principal(tracciato));

		Long idApplicazione = idApplicazione(idA2A).orElse(null);
		if (!risposta.ok()) {
			return rifiuto(risposta, idApplicazione, idPendenza);
		}
		Optional<RiferimentoVersamento> versamento = riferimento(idApplicazione, idPendenza);
		Optional<JsonNode> corpoRisposta = leggi(risposta.body());
		return EsitoCaricamento.builder()
				.stato(StatoOperazione.ESEGUITO_OK)
				.codVersamentoEnte(idPendenza)
				.idApplicazione(idApplicazione)
				.idVersamento(versamento.map(RiferimentoVersamento::id).orElse(null))
				.iuv(versamento.map(RiferimentoVersamento::iuvVersamento).orElse(null))
				.numeroAvviso(corpoRisposta.map(n -> testo(n, "numeroAvviso")).orElse(null))
				.dati(corpoRisposta.map(this::avviso).orElse(null))
				.build();
	}

	@Override
	public EsitoCaricamento annullaPendenza(AnnullamentoPendenza annullamento, Tracciato tracciato) {
		String idA2A = annullamento.getIdA2A();
		String idPendenza = annullamento.getIdPendenza();
		Long idApplicazione = idApplicazione(idA2A).orElse(null);
		Optional<RiferimentoVersamento> versamento = riferimento(idApplicazione, idPendenza);

		if (versamento.isPresent()) {
			Long idDominio = this.dominioRepository.findId(tracciato.getCodDominio()).orElse(null);
			if (!versamento.get().idDominio().equals(idDominio)) {
				return identificato(EsitoCaricamento.ko(FaultEsito.richiestaNonValida(
						"La pendenza non appartiene al dominio del tracciato [" + tracciato.getCodDominio() + "]")),
						idApplicazione, idPendenza);
			}
		}

		List<ObjectNode> operazioni = new ArrayList<>();
		operazioni.add(sostituzione("/stato", "ANNULLATA"));
		String motivo = annullamento.getMotivoAnnullamento();
		if (motivo != null && !motivo.isBlank()) {
			operazioni.add(sostituzione("/descrizioneStato", motivo));
		}
		RispostaPendenze risposta = this.client.patch(idA2A, idPendenza, operazioni, this.operatore.principal(tracciato));
		if (!risposta.ok()) {
			return rifiuto(risposta, idApplicazione, idPendenza);
		}
		return annullata(idA2A, idApplicazione, versamento.orElse(null), idPendenza);
	}

	private ObjectNode sostituzione(String path, String valore) {
		ObjectNode operazione = this.objectMapper.createObjectNode();
		operazione.put("op", "REPLACE");
		operazione.put("path", path);
		operazione.put("value", valore);
		return operazione;
	}

	private static EsitoCaricamento annullata(String idA2A, Long idApplicazione, RiferimentoVersamento versamento,
			String idPendenza) {
		return EsitoCaricamento.builder()
				.stato(StatoOperazione.ESEGUITO_OK)
				.dettaglioEsito("Versamento [CodApplicazione:" + idA2A + " Id:" + idPendenza
						+ "] eliminato con successo")
				.codVersamentoEnte(idPendenza)
				.idApplicazione(idApplicazione)
				.idVersamento(versamento == null ? null : versamento.id())
				.iuv(versamento == null ? null : versamento.iuvVersamento())
				.build();
	}

	/** Esito di una risposta non positiva, con le informazioni dell'applicazione e della pendenza. */
	private EsitoCaricamento rifiuto(RispostaPendenze risposta, Long idApplicazione, String idPendenza) {
		return identificato(RifiutoPendenzeApi.esito(risposta, this.objectMapper), idApplicazione, idPendenza);
	}

	private static EsitoCaricamento identificato(EsitoCaricamento esito, Long idApplicazione, String idPendenza) {
		esito.setIdApplicazione(idApplicazione);
		esito.setCodVersamentoEnte(idPendenza);
		return esito;
	}

	/** Dati dell'avviso presenti nella risposta di un inserimento. */
	private ObjectNode avviso(JsonNode risposta) {
		ObjectNode avviso = this.objectMapper.createObjectNode();
		for (String campo : CAMPI_AVVISO) {
			JsonNode valore = risposta.path(campo);
			if (valore.isMissingNode() || valore.isNull()) {
				continue;
			}
			if (campo.equals("stato")) {
				String stato = STATI_AVVISO.get(valore.asString(""));
				if (stato != null) {
					avviso.put(campo, stato);
				}
			} else {
				avviso.set(campo, valore);
			}
		}
		return avviso;
	}

	private static String testo(JsonNode nodo, String campo) {
		JsonNode valore = nodo.path(campo);
		return valore.isString() && !valore.asString().isBlank() ? valore.asString() : null;
	}

	private Optional<JsonNode> leggi(byte[] body) {
		if (body == null || body.length == 0) {
			return Optional.empty();
		}
		try {
			return Optional.of(this.objectMapper.reader()
					.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
					.readTree(body));
		} catch (JacksonException e) {
			return Optional.empty();
		}
	}

	private Optional<Long> idApplicazione(String idA2A) {
		return this.applicazioneRepository.findId(idA2A);
	}

	private Optional<RiferimentoVersamento> riferimento(Long idApplicazione, String idPendenza) {
		return idApplicazione == null ? Optional.empty()
				: this.versamentoRepository.findRiferimento(idApplicazione, idPendenza);
	}

}
