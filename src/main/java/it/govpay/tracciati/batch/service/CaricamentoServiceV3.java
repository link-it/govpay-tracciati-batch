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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Service;

import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.FaultEsito;
import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.PendenzeApiSenzaRispostaException;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Esegue una operazione di un tracciato v3 con le API di {@code govpay-pendenze-api}, con una sola
 * chiamata e senza nuovi tentativi. Il database non e' usato.
 *
 * <p>Un'opzione indicata da debitore e tipologia e' risolta nell'{@code idOpzionePagamento}
 * leggendo la posizione da pendenze-api: le opzioni annullate sono ignorate, e non trovare
 * l'opzione o trovarne piu' di una rifiuta l'operazione senza scrivere.</p>
 */
@Service
public class CaricamentoServiceV3 {

	private static final Logger log = LoggerFactory.getLogger(CaricamentoServiceV3.class);

	private static final String POSIZIONI = "/posizioni-debitorie/{idA2A}";
	private static final String POSIZIONE = POSIZIONI + "/{idPosizione}";
	private static final String DEBITORE = POSIZIONE + "/debitori/{debitore}";
	private static final String OPZIONI = POSIZIONE + "/opzioni-pagamento";
	private static final String OPZIONE = OPZIONI + "/{idOpzione}";
	private static final String PENDENZE_OPZIONE = OPZIONE + "/pendenze";
	private static final String PENDENZA = "/pendenze/{idA2A}/{idPendenza}";

	private final PendenzeApiClient client;
	private final ObjectMapper objectMapper;
	private final OperatoreTracciato operatore;

	public CaricamentoServiceV3(PendenzeApiClient client, ObjectMapper objectMapper, OperatoreTracciato operatore) {
		this.client = client;
		this.objectMapper = objectMapper;
		this.operatore = operatore;
	}

	/** Esito dell'operazione: ogni errore, anche imprevisto, e' un esito negativo. */
	public EsitoCaricamento esegui(OperazioneTracciatoV3 operazione, Tracciato tracciato) {
		try {
			return eseguiChiamata(operazione, tracciato, this.operatore.principal(tracciato));
		} catch (PendenzeApiSenzaRispostaException e) {
			log.warn("Tracciato {}, operazione {}: {}", tracciato.getId(), operazione.getId(), e.getMessage());
			EsitoCaricamento esito = EsitoCaricamento.ko(FaultEsito.erroreInterno(e.getMessage()));
			esito.setIncerto(e.getMessage() != null && e.getMessage().startsWith("Esito incerto"));
			return esito;
		} catch (RuntimeException e) {
			log.error("Tracciato {}, operazione {}: errore imprevisto", tracciato.getId(), operazione.getId(), e);
			EsitoCaricamento esito = EsitoCaricamento.ko(FaultEsito.erroreInterno(
					"Errore imprevisto, l'operazione potrebbe essere stata eseguita: " + e.getMessage()));
			esito.setIncerto(true);
			return esito;
		}
	}

	/** Posizione di una pendenza esistente: il suo codice documento, il dominio estraneo o l'impossibilita' di leggerla. */
	public record PosizionePendenza(String codDocumento, boolean fuoriDominio) {

		static PosizionePendenza nonRisolta() {
			return new PosizionePendenza(null, false);
		}
	}

	/**
	 * Legge da pendenze-api la posizione di una pendenza esistente. Se la pendenza e' di un dominio
	 * diverso da quello del tracciato lo segnala: l'operazione non deve essere eseguita. Se la
	 * lettura non riesce non c'e' nulla da dedurre e la chiamata dell'operazione ne riportera' l'errore.
	 */
	public PosizionePendenza posizioneDellaPendenza(Tracciato tracciato, String idA2A, String idPendenza) {
		try {
			RispostaPendenze risposta = this.client.v3(HttpMethod.GET, null, this.operatore.principal(tracciato),
					PENDENZA, idA2A, idPendenza);
			if (!risposta.ok()) {
				return PosizionePendenza.nonRisolta();
			}
			JsonNode pendenza = this.objectMapper.readTree(risposta.body());
			String idPosizione = pendenza.path("posizioneDebitoria").path("idPosizioneDebitoria").asString("");
			String idDominio = pendenza.path("idDominio").asString("");
			String prefisso = idA2A + tracciato.getCodDominio();
			boolean dellaPosizione = idPosizione.startsWith(prefisso) && idPosizione.length() > prefisso.length();
			if (!idDominio.isEmpty() ? !idDominio.equals(tracciato.getCodDominio())
					: !idPosizione.isEmpty() && !dellaPosizione) {
				return new PosizionePendenza(null, true);
			}
			return dellaPosizione ? new PosizionePendenza(idPosizione.substring(prefisso.length()), false)
					: PosizionePendenza.nonRisolta();
		} catch (RuntimeException e) {
			log.warn("Tracciato {}: posizione della pendenza {} non letta: {}", tracciato.getId(), idPendenza,
					e.getMessage());
			return PosizionePendenza.nonRisolta();
		}
	}

	private EsitoCaricamento eseguiChiamata(OperazioneTracciatoV3 op, Tracciato tracciato, String principal) {
		String idA2A = op.getIdA2A();
		String idPosizione = op.getCodDocumento() == null ? null
				: idA2A + tracciato.getCodDominio() + op.getCodDocumento();
		return switch (op.getTipo()) {
		case ADD_POSIZIONE -> esito(op,
				this.client.v3(HttpMethod.POST, op.getRichiesta(), principal, POSIZIONI, idA2A));
		case PATCH_POSIZIONE -> esito(op,
				this.client.v3(HttpMethod.PATCH, op.getPatch(), principal, POSIZIONE, idA2A, idPosizione));
		case ADD_DEBITORE -> esito(op, this.client.v3(HttpMethod.POST, op.getRichiesta(), principal,
				POSIZIONE + "/debitori", idA2A, idPosizione));
		case PATCH_DEBITORE -> esito(op, this.client.v3(HttpMethod.PATCH, op.getPatch(), principal, DEBITORE, idA2A,
				idPosizione, op.getDebitore()));
		case DEL_DEBITORE -> esito(op, this.client.v3(HttpMethod.DELETE, null, principal, DEBITORE, idA2A,
				idPosizione, op.getDebitore()));
		case ADD_OPZIONE -> esito(op, this.client.v3(HttpMethod.POST, op.getOpzioni(), principal, OPZIONI, idA2A,
				idPosizione));
		case ANNULLA_OPZIONE -> sullOpzione(op, idPosizione, principal, stato("ANNULLATA"));
		case RIPR_OPZIONE -> sullOpzione(op, idPosizione, principal, stato("DISPONIBILE"));
		case SEND_OPZIONE -> sullOpzione(op, idPosizione, principal, op.getPatch());
		case ADD_PENDENZA -> {
			Opzione opzione = opzione(op, idPosizione, principal);
			yield opzione.errore() != null ? opzione.errore()
					: esito(op, this.client.v3(HttpMethod.POST, op.getRichiesta(), principal, PENDENZE_OPZIONE, idA2A,
							idPosizione, opzione.id()));
		}
		case PUT_PENDENZA -> esito(op,
				this.client.v3(HttpMethod.PUT, op.getRichiesta(), principal, PENDENZA, idA2A, op.getIdPendenza()));
		case ANNULLA_PEND -> esito(op, this.client.patch(idA2A, op.getIdPendenza(),
				List.of(sostituzione("/stato", "ANNULLATA")), principal));
		case RIPR_PEND -> esito(op, this.client.patch(idA2A, op.getIdPendenza(),
				List.of(sostituzione("/stato", "NON_ESEGUITA")), principal));
		default -> EsitoCaricamento.ko(
				FaultEsito.richiestaNonValida("Tipo di operazione non supportato: " + op.getTipo()));
		};
	}

	/** Modifica di un'opzione: ne risolve l'identificativo, poi la modifica con il JSON Patch indicato. */
	private EsitoCaricamento sullOpzione(OperazioneTracciatoV3 op, String idPosizione, String principal,
			JsonNode patch) {
		Opzione opzione = opzione(op, idPosizione, principal);
		if (opzione.errore() != null) {
			return opzione.errore();
		}
		return esito(op, this.client.v3(HttpMethod.PATCH, patch, principal, OPZIONE, op.getIdA2A(), idPosizione,
				opzione.id()));
	}

	private ArrayNode stato(String valore) {
		ArrayNode patch = this.objectMapper.createArrayNode();
		ObjectNode operazione = patch.addObject();
		operazione.put("op", "replace");
		operazione.put("path", "/stato");
		operazione.put("value", valore);
		return patch;
	}

	private ObjectNode sostituzione(String path, String valore) {
		ObjectNode operazione = this.objectMapper.createObjectNode();
		operazione.put("op", "REPLACE");
		operazione.put("path", path);
		operazione.put("value", valore);
		return operazione;
	}

	private record Opzione(String id, EsitoCaricamento errore) {
	}

	/** L'opzione indicata dall'operazione: l'identificativo, se dato, altrimenti quella di debitore e tipologia. */
	private Opzione opzione(OperazioneTracciatoV3 op, String idPosizione, String principal) {
		if (op.getIdOpzionePagamento() != null) {
			return new Opzione(op.getIdOpzionePagamento(), null);
		}
		RispostaPendenze risposta = this.client.v3(HttpMethod.GET, null, principal, POSIZIONE, op.getIdA2A(),
				idPosizione);
		if (!risposta.ok()) {
			return new Opzione(null, RifiutoPendenzeApi.esito(risposta, this.objectMapper));
		}
		JsonNode posizione = leggi(risposta.body());
		JsonNode debitore = null;
		for (JsonNode candidato : posizione.path("debitori")) {
			if (op.getDebitore().equalsIgnoreCase(candidato.path("soggetto").path("identificativo").asString(""))) {
				debitore = candidato;
				break;
			}
		}
		if (debitore == null) {
			return rifiutata("Il debitore [" + op.getDebitore() + "] non e' nella posizione debitoria");
		}
		List<String> trovate = new ArrayList<>();
		for (JsonNode opzione : debitore.path("opzioniPagamento")) {
			if (op.getTipologia().equals(opzione.path("tipologia").asString(""))
					&& !"ANNULLATA".equals(opzione.path("stato").asString(""))) {
				trovate.add(opzione.path("idOpzionePagamento").asString(""));
			}
		}
		if (trovate.isEmpty()) {
			return rifiutata("Il debitore [" + op.getDebitore() + "] non ha un'opzione di pagamento "
					+ op.getTipologia() + " non annullata");
		}
		if (trovate.size() > 1) {
			return rifiutata("Il debitore [" + op.getDebitore() + "] ha " + trovate.size()
					+ " opzioni di pagamento " + op.getTipologia() + " non annullate: indicare idOpzionePagamento");
		}
		return new Opzione(trovate.get(0), null);
	}

	private static Opzione rifiutata(String motivo) {
		return new Opzione(null, EsitoCaricamento.ko(FaultEsito.richiestaNonValida(motivo)));
	}

	private EsitoCaricamento esito(OperazioneTracciatoV3 op, RispostaPendenze risposta) {
		if (!risposta.ok()) {
			EsitoCaricamento esito = RifiutoPendenzeApi.esito(risposta, this.objectMapper);
			esito.setCodVersamentoEnte(op.getIdPendenza());
			return esito;
		}
		JsonNode corpo = leggi(risposta.body());
		return EsitoCaricamento.builder()
				.stato(StatoOperazione.ESEGUITO_OK)
				.codVersamentoEnte(op.getIdPendenza())
				.dati(corpo.isMissingNode() ? null : corpo)
				.build();
	}

	/** Corpo JSON della risposta; un nodo mancante se assente o non leggibile. */
	private JsonNode leggi(byte[] body) {
		if (body == null || body.length == 0) {
			return this.objectMapper.missingNode();
		}
		try {
			return this.objectMapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
					.readTree(body);
		} catch (JacksonException e) {
			return this.objectMapper.missingNode();
		}
	}
}
