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
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import it.govpay.tracciati.batch.dto.AnnullamentoPendenza;
import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import it.govpay.tracciati.batch.repository.ApplicazioneAnagraficaRepository;
import it.govpay.tracciati.batch.repository.DominioAnagraficaRepository;
import it.govpay.tracciati.batch.repository.OperatoreRepository;
import it.govpay.tracciati.batch.repository.RiferimentoVersamento;
import it.govpay.tracciati.batch.repository.VersamentoRepository;
import tools.jackson.core.JacksonException;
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

	private static final String STATO_ANNULLATO = "ANNULLATO";

	/** Risposte il cui motivo e' riportato cosi' com'e' nell'esito. */
	private static final Set<Integer> RIFIUTI = Set.of(400, 403, 404, 409, 422);

	private final PendenzeApiClient client;
	private final ObjectMapper objectMapper;
	private final ApplicazioneAnagraficaRepository applicazioneRepository;
	private final DominioAnagraficaRepository dominioRepository;
	private final VersamentoRepository versamentoRepository;
	private final OperatoreRepository operatoreRepository;

	public CaricamentoServicePendenzeApi(PendenzeApiClient client, ObjectMapper objectMapper,
			ApplicazioneAnagraficaRepository applicazioneRepository, DominioAnagraficaRepository dominioRepository,
			VersamentoRepository versamentoRepository, OperatoreRepository operatoreRepository) {
		this.client = client;
		this.objectMapper = objectMapper;
		this.applicazioneRepository = applicazioneRepository;
		this.dominioRepository = dominioRepository;
		this.versamentoRepository = versamentoRepository;
		this.operatoreRepository = operatoreRepository;
	}

	@Override
	public EsitoCaricamento caricaPendenza(ObjectNode pendenza, Tracciato tracciato) {
		String idA2A = pendenza.path("idA2A").asString();
		String idPendenza = pendenza.path("idPendenza").asString();
		ObjectNode corpo = pendenza.deepCopy();
		corpo.remove(CAMPI_NON_INVIATI);

		RispostaPendenze risposta = this.client.put(idA2A, idPendenza, corpo, operatore(tracciato));

		Long idApplicazione = idApplicazione(idA2A).orElse(null);
		if (!risposta.ok()) {
			return rifiuto(risposta, idApplicazione, idPendenza);
		}
		Optional<RiferimentoVersamento> versamento = riferimento(idApplicazione, idPendenza);
		return EsitoCaricamento.builder()
				.stato(StatoOperazione.ESEGUITO_OK)
				.codVersamentoEnte(idPendenza)
				.idApplicazione(idApplicazione)
				.idVersamento(versamento.map(RiferimentoVersamento::id).orElse(null))
				.iuv(versamento.map(RiferimentoVersamento::iuvVersamento).orElse(null))
				.numeroAvviso(leggi(risposta.body()).map(n -> testo(n, "numeroAvviso")).orElse(null))
				.datiRisposta(risposta.body())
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
				return ko("La pendenza non appartiene al dominio del tracciato [" + tracciato.getCodDominio() + "]",
						idApplicazione, idPendenza);
			}
			if (STATO_ANNULLATO.equals(versamento.get().statoVersamento())) {
				return annullata(idApplicazione, versamento.get(), idPendenza, null);
			}
		}

		List<ObjectNode> operazioni = new ArrayList<>();
		operazioni.add(sostituzione("/stato", "ANNULLATA"));
		String motivo = annullamento.getMotivoAnnullamento();
		if (motivo != null && !motivo.isBlank()) {
			operazioni.add(sostituzione("/descrizioneStato", motivo));
		}
		RispostaPendenze risposta = this.client.patch(idA2A, idPendenza, operazioni, operatore(tracciato));
		if (!risposta.ok()) {
			return rifiuto(risposta, idApplicazione, idPendenza);
		}
		return annullata(idApplicazione, versamento.orElse(null), idPendenza, risposta.body());
	}

	private ObjectNode sostituzione(String path, String valore) {
		ObjectNode operazione = this.objectMapper.createObjectNode();
		operazione.put("op", "REPLACE");
		operazione.put("path", path);
		operazione.put("value", valore);
		return operazione;
	}

	private static EsitoCaricamento annullata(Long idApplicazione, RiferimentoVersamento versamento,
			String idPendenza, byte[] datiRisposta) {
		return EsitoCaricamento.builder()
				.stato(StatoOperazione.ESEGUITO_OK)
				.codVersamentoEnte(idPendenza)
				.idApplicazione(idApplicazione)
				.idVersamento(versamento == null ? null : versamento.id())
				.iuv(versamento == null ? null : versamento.iuvVersamento())
				.datiRisposta(datiRisposta)
				.build();
	}

	private EsitoCaricamento rifiuto(RispostaPendenze risposta, Long idApplicazione, String idPendenza) {
		EsitoCaricamento esito = ko(dettaglioNegativo(risposta), idApplicazione, idPendenza);
		esito.setDatiRisposta(risposta.body());
		return esito;
	}

	private String dettaglioNegativo(RispostaPendenze risposta) {
		Optional<String> motivo = leggi(risposta.body())
				.map(CaricamentoServicePendenzeApi::descrizione)
				.filter(d -> !d.isBlank());
		int stato = risposta.stato();
		if (RIFIUTI.contains(stato)) {
			return motivo.orElse("Richiesta rifiutata da govpay-pendenze-api (HTTP " + stato + ")");
		}
		String dettaglio = "govpay-pendenze-api ha risposto HTTP " + stato
				+ motivo.map(m -> ": " + m).orElse("");
		return stato >= 500 ? "Esito incerto, l'operazione potrebbe essere stata eseguita: " + dettaglio : dettaglio;
	}

	private static EsitoCaricamento ko(String dettaglio, Long idApplicazione, String idPendenza) {
		EsitoCaricamento esito = EsitoCaricamento.ko(dettaglio);
		esito.setIdApplicazione(idApplicazione);
		esito.setCodVersamentoEnte(idPendenza);
		return esito;
	}

	/** {@code detail} del problema (RFC 7807) della risposta; {@code title} se manca il dettaglio. */
	private static String descrizione(JsonNode problema) {
		String dettaglio = testo(problema, "detail");
		if (dettaglio != null) {
			return dettaglio;
		}
		String titolo = testo(problema, "title");
		return titolo == null ? "" : titolo;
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
			return Optional.of(this.objectMapper.readTree(body));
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

	private String operatore(Tracciato tracciato) {
		return tracciato.getIdOperatore() == null ? null
				: this.operatoreRepository.findPrincipal(tracciato.getIdOperatore()).orElse(null);
	}
}
