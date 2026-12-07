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
package it.govpay.tracciati.batch.stampe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.service.OperatoreTracciato;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Stabilisce gli avvisi di un tracciato v3: uno per ogni posizione e debitore toccati da almeno
 * un'operazione riuscita, sullo stato finale. Le operazioni sulla posizione toccano tutti i suoi
 * debitori; quelle su un debitore, su una sua opzione o su una sua pendenza, il solo debitore.
 * Un debitore rimosso non e' stampato.
 *
 * <p>I debitori della posizione e la posizione e il debitore di una pendenza indicata solo per
 * {@code idPendenza} sono letti da pendenze-api. Se non si riescono a leggere la stampa non e'
 * richiesta e conta come negativa. Lingua secondaria e testi sono quelli dell'ultima operazione
 * riuscita della posizione che li porta, altrimenti l'avviso e' in italiano.</p>
 */
@Component
public class PianificazioneStampeV3 {

	private static final Logger log = LoggerFactory.getLogger(PianificazioneStampeV3.class);
	private static final int PAGE_SIZE = 500;

	private record Posizione(String idA2A, String idPosizione) {
	}

	/** Posizione e debitore di una pendenza, letti una sola volta. */
	private record PosizioneDebitore(Posizione posizione, String debitore) {
	}

	/** Debitori da stampare di una posizione, con la personalizzazione dell'avviso. */
	private static final class Obiettivo {
		private boolean tutti;
		private final Set<String> debitori = new LinkedHashSet<>();
		private ObjectNode personalizzazione;

		void aggiungi(String identificativo) {
			if (debitori.stream().noneMatch(d -> d.equalsIgnoreCase(identificativo))) {
				debitori.add(identificativo);
			}
		}

		void rimuovi(String identificativo) {
			debitori.removeIf(d -> d.equalsIgnoreCase(identificativo));
		}
	}

	private final OperazioneRepository operazioneRepository;
	private final PendenzeApiClient client;
	private final OperatoreTracciato operatore;
	private final ObjectMapper objectMapper;

	public PianificazioneStampeV3(OperazioneRepository operazioneRepository, PendenzeApiClient client,
			OperatoreTracciato operatore, ObjectMapper objectMapper) {
		this.operazioneRepository = operazioneRepository;
		this.client = client;
		this.operatore = operatore;
		this.objectMapper = objectMapper;
	}

	public PianoStampe pianifica(Tracciato tracciato) {
		String principal = this.operatore.principal(tracciato);
		Map<Posizione, Obiettivo> obiettivi = new LinkedHashMap<>();
		Map<List<String>, PosizioneDebitore> pendenze = new HashMap<>();
		Set<List<String>> pendenzeNonTrovate = new HashSet<>();
		int nonTrovate = 0;

		for (Operazione operazione : riuscite(tracciato.getId())) {
			JsonNode richiesta = leggi(operazione.getDatiRichiesta());
			String idA2A = richiesta.path("idA2A").asString("");
			switch (operazione.getTipoOperazione()) {
			case ADD_POSIZIONE -> {
				Obiettivo obiettivo = obiettivo(obiettivi, posizione(tracciato, idA2A,
						richiesta.path("richiesta").path("codDocumento").asString("")));
				obiettivo.tutti = true;
				personalizza(obiettivo, richiesta);
			}
			case PATCH_POSIZIONE -> {
				Obiettivo obiettivo = obiettivo(obiettivi,
						posizione(tracciato, idA2A, richiesta.path("codDocumento").asString("")));
				obiettivo.tutti = true;
				personalizza(obiettivo, richiesta);
			}
			case ADD_DEBITORE -> obiettivo(obiettivi,
					posizione(tracciato, idA2A, richiesta.path("codDocumento").asString("")))
							.aggiungi(richiesta.path("richiesta").path("soggetto").path("identificativo").asString(""));
			case PATCH_DEBITORE -> {
				Obiettivo obiettivo = obiettivo(obiettivi,
						posizione(tracciato, idA2A, richiesta.path("codDocumento").asString("")));
				obiettivo.rimuovi(richiesta.path("debitore").asString(""));
				obiettivo.aggiungi(debitoreDopoPatch(richiesta));
			}
			case DEL_DEBITORE -> obiettivo(obiettivi,
					posizione(tracciato, idA2A, richiesta.path("codDocumento").asString("")))
							.rimuovi(richiesta.path("debitore").asString(""));
			case ADD_OPZIONE, ANNULLA_OPZIONE, RIPR_OPZIONE, SEND_OPZIONE, ADD_PENDENZA -> {
				Obiettivo obiettivo = obiettivo(obiettivi,
						posizione(tracciato, idA2A, richiesta.path("codDocumento").asString("")));
				String debitore = richiesta.path("debitore").asString("");
				if (debitore.isEmpty()) {
					obiettivo.tutti = true;
				} else {
					obiettivo.aggiungi(debitore);
				}
			}
			case PUT_PENDENZA, ANNULLA_PEND, RIPR_PEND -> {
				List<String> chiave = List.of(idA2A, richiesta.path("idPendenza").asString(""));
				if (pendenzeNonTrovate.contains(chiave)) {
					break;
				}
				PosizioneDebitore nota = pendenze.get(chiave);
				if (nota == null) {
					Lettura lettura = leggiPendenza(principal, chiave);
					if (lettura.stato() == 404) {
						// non esiste piu' (tolta con il suo debitore): nulla da stampare
						pendenzeNonTrovate.add(chiave);
						break;
					}
					JsonNode pendenza = lettura.contenuto();
					if (pendenza == null) {
						pendenzeNonTrovate.add(chiave);
						nonTrovate++;
						break;
					}
					nota = new PosizioneDebitore(
							new Posizione(idA2A,
									pendenza.path("posizioneDebitoria").path("idPosizioneDebitoria").asString("")),
							pendenza.path("debitore").path("identificativo").asString(""));
					pendenze.put(chiave, nota);
				}
				obiettivo(obiettivi, nota.posizione()).aggiungi(nota.debitore());
			}
			default -> {
				// le operazioni non v3 non richiedono avvisi
			}
			}
		}

		List<RichiestaAvviso> richieste = new ArrayList<>();
		Set<String> nomi = new HashSet<>();
		for (Map.Entry<Posizione, Obiettivo> voce : obiettivi.entrySet()) {
			Posizione posizione = voce.getKey();
			Obiettivo obiettivo = voce.getValue();
			Set<String> debitori = new LinkedHashSet<>(obiettivo.debitori);
			if (obiettivo.tutti) {
				List<String> tutti = debitoriDellaPosizione(principal, posizione);
				if (tutti == null) {
					nonTrovate++;
				} else {
					debitori.clear();
					debitori.addAll(tutti);
				}
			}
			for (String debitore : debitori) {
				richieste.add(new RichiestaAvviso(posizione.idA2A(), null, posizione.idPosizione(), debitore,
						obiettivo.personalizzazione == null ? this.objectMapper.createObjectNode()
								: obiettivo.personalizzazione,
						nome(tracciato, posizione, nomi), 1));
			}
		}
		return new PianoStampe(richieste, 0, nonTrovate, Map.of());
	}

	private List<Operazione> riuscite(Long idTracciato) {
		List<Operazione> riuscite = new ArrayList<>();
		int pagina = 0;
		List<Operazione> operazioni;
		do {
			operazioni = this.operazioneRepository.findByIdTracciatoOrderByLineaElaborazioneAsc(idTracciato,
					PageRequest.of(pagina++, PAGE_SIZE));
			operazioni.stream().filter(o -> o.getStato() == StatoOperazione.ESEGUITO_OK).forEach(riuscite::add);
		} while (operazioni.size() == PAGE_SIZE);
		return riuscite;
	}

	private static Obiettivo obiettivo(Map<Posizione, Obiettivo> obiettivi, Posizione posizione) {
		return obiettivi.computeIfAbsent(posizione, k -> new Obiettivo());
	}

	private static Posizione posizione(Tracciato tracciato, String idA2A, String codDocumento) {
		return new Posizione(idA2A, idA2A + tracciato.getCodDominio() + codDocumento);
	}

	private static void personalizza(Obiettivo obiettivo, JsonNode richiesta) {
		if (richiesta.path("personalizzazioneAvviso") instanceof ObjectNode blocco) {
			obiettivo.personalizzazione = blocco;
		}
	}

	/** L'identificativo del debitore dopo la modifica: quello nuovo se la modifica lo sostituisce. */
	private static String debitoreDopoPatch(JsonNode richiesta) {
		String debitore = richiesta.path("debitore").asString("");
		for (JsonNode operazione : richiesta.path("patch")) {
			if ("/soggetto/identificativo".equals(operazione.path("path").asString(""))
					&& "replace".equalsIgnoreCase(operazione.path("op").asString(""))
					&& operazione.path("value").isString()) {
				debitore = operazione.path("value").asString();
			}
		}
		return debitore;
	}

	/** Esito di una lettura: stato HTTP (0 se non e' arrivata risposta) e contenuto se riuscita. */
	private record Lettura(int stato, JsonNode contenuto) {
	}

	private Lettura leggiPendenza(String principal, List<String> chiave) {
		return leggiConStato(principal, "/pendenze/{idA2A}/{idPendenza}", chiave.get(0), chiave.get(1));
	}

	private List<String> debitoriDellaPosizione(String principal, Posizione posizione) {
		JsonNode dettaglio = leggi(principal, "/posizioni-debitorie/{idA2A}/{idPosizione}", posizione.idA2A(),
				posizione.idPosizione());
		if (dettaglio == null) {
			return null;
		}
		List<String> debitori = new ArrayList<>();
		for (JsonNode debitore : dettaglio.path("debitori")) {
			debitori.add(debitore.path("soggetto").path("identificativo").asString(""));
		}
		return debitori;
	}

	/** Lettura da pendenze-api, o null se non e' riuscita. */
	private JsonNode leggi(String principal, String path, Object... variabili) {
		return leggiConStato(principal, path, variabili).contenuto();
	}

	private Lettura leggiConStato(String principal, String path, Object... variabili) {
		try {
			RispostaPendenze risposta = this.client.v3(HttpMethod.GET, null, principal, path, variabili);
			if (!risposta.ok()) {
				log.warn("Lettura {} {} non riuscita: HTTP {}", path, List.of(variabili), risposta.stato());
				return new Lettura(risposta.stato(), null);
			}
			return new Lettura(risposta.stato(), leggi(risposta.body()));
		} catch (RuntimeException e) {
			log.warn("Lettura {} {} non riuscita: {}", path, List.of(variabili), e.getMessage());
			return new Lettura(0, null);
		}
	}

	private JsonNode leggi(byte[] contenuto) {
		if (contenuto == null || contenuto.length == 0) {
			return this.objectMapper.missingNode();
		}
		try {
			return this.objectMapper.readTree(contenuto);
		} catch (JacksonException e) {
			return this.objectMapper.missingNode();
		}
	}

	/** {@code <dominio>_DOC_<codDocumento>}, distinto da quelli gia' assegnati da un progressivo. */
	private static String nome(Tracciato tracciato, Posizione posizione, Set<String> assegnati) {
		String base = tracciato.getCodDominio() + "_DOC_" + codDocumento(tracciato, posizione);
		String nome = base;
		for (int progressivo = 2; !assegnati.add(nome); progressivo++) {
			nome = base + "_" + progressivo;
		}
		return nome;
	}

	/** Il codice documento dell'IUPD: quello che segue l'applicazione e il dominio. */
	private static String codDocumento(Tracciato tracciato, Posizione posizione) {
		String prefisso = posizione.idA2A() + tracciato.getCodDominio();
		return posizione.idPosizione().startsWith(prefisso) && posizione.idPosizione().length() > prefisso.length()
				? posizione.idPosizione().substring(prefisso.length())
				: posizione.idPosizione();
	}
}
