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
package it.govpay.tracciati.batch.pendenze;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Client di {@code govpay-pendenze-api}: scritture delle pendenze (v2) e stampa degli avvisi
 * (v3), chiamate con l'utenza del batch per conto dell'applicazione {@code idA2A}. L'operatore che ha caricato il tracciato e' indicato
 * nell'header {@value #ON_BEHALF_OF_HEADER}.
 *
 * <p>Ogni chiamata e' eseguita una sola volta. L'assenza di risposta solleva
 * {@link PendenzeApiSenzaRispostaException}.</p>
 */
@Component
public class PendenzeApiClient {

	public static final String ON_BEHALF_OF_HEADER = "GOVPAY-ON-BEHALF-OF";

	private static final MediaType JSON_PATCH = MediaType.valueOf("application/json-patch+json");
	private static final String PATH_PENDENZA = "/pendenze/{idA2A}/{idPendenza}";
	private static final String PATH_STAMPA_POSIZIONE =
			"/posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/stampa?idDebitore={idDebitore}";

	private final ObjectMapper objectMapper;
	private final RestClient scritture;
	private final RestClient stampe;

	public PendenzeApiClient(ObjectMapper objectMapper,
			@Value("${govpay.tracciati.pendenze-api.base-url:}") String baseUrl,
			@Value("${govpay.tracciati.pendenze-api.v3-base-url:}") String baseUrlV3,
			@Value("${govpay.tracciati.pendenze-api.username:}") String username,
			@Value("${govpay.tracciati.pendenze-api.password:}") String password,
			@Value("${govpay.tracciati.pendenze-api.connect-timeout-ms:10000}") int connectTimeoutMs,
			@Value("${govpay.tracciati.pendenze-api.read-timeout-ms:60000}") int readTimeoutMs) {
		this.objectMapper = objectMapper;
		HttpClient httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofMillis(connectTimeoutMs))
				.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
		this.scritture = client(requestFactory, baseUrl, username, password);
		this.stampe = client(requestFactory, baseUrlV3, username, password);
	}

	/** Null se l'URL non e' configurato. */
	private static RestClient client(JdkClientHttpRequestFactory requestFactory, String baseUrl, String username,
			String password) {
		if (baseUrl.isBlank()) {
			return null;
		}
		RestClient.Builder builder = RestClient.builder().requestFactory(requestFactory).baseUrl(baseUrl);
		if (!username.isBlank()) {
			builder.defaultHeaders(headers -> headers.setBasicAuth(username, password));
		}
		return builder.build();
	}

	/** Inserimento o aggiornamento: {@code PUT /pendenze/{idA2A}/{idPendenza}}. */
	public RispostaPendenze put(String idA2A, String idPendenza, ObjectNode pendenza, String operatore) {
		return scrivi(HttpMethod.PUT, idA2A, idPendenza, pendenza, operatore);
	}

	/** Modifica parziale: {@code PATCH /pendenze/{idA2A}/{idPendenza}}. */
	public RispostaPendenze patch(String idA2A, String idPendenza, List<ObjectNode> operazioni, String operatore) {
		return scrivi(HttpMethod.PATCH, idA2A, idPendenza, operazioni, operatore);
	}

	/** Avviso PDF di una pendenza: {@code POST /pendenze/{idA2A}/{idPendenza}/stampa} (v3). */
	public RispostaPendenze stampaPendenza(String idA2A, String idPendenza, ObjectNode personalizzazione,
			String operatore) {
		return stampa(personalizzazione, operatore, PATH_PENDENZA + "/stampa", idA2A, idPendenza);
	}

	/**
	 * Avviso PDF di un debitore di una posizione debitoria:
	 * {@code POST /posizioni-debitorie/{idA2A}/{idPosizioneDebitoria}/stampa} (v3).
	 */
	public RispostaPendenze stampaPosizione(String idA2A, String idPosizioneDebitoria, String idDebitore,
			ObjectNode personalizzazione, String operatore) {
		return stampa(personalizzazione, operatore, PATH_STAMPA_POSIZIONE, idA2A, idPosizioneDebitoria, idDebitore);
	}

	/**
	 * Chiamata alle API v3 con risposta JSON: {@code corpo} e' null per GET e DELETE; con PATCH il
	 * corpo e' un JSON Patch. {@code path} e' relativo all'URL base v3.
	 */
	public RispostaPendenze v3(HttpMethod metodo, Object corpo, String operatore, String path,
			Object... variabili) {
		return invia(configurato(this.stampe, "v3-base-url"), metodo,
				metodo == HttpMethod.PATCH ? JSON_PATCH : MediaType.APPLICATION_JSON, MediaType.APPLICATION_JSON,
				corpo, operatore, path, variabili);
	}

	private RispostaPendenze scrivi(HttpMethod metodo, String idA2A, String idPendenza, Object corpo,
			String operatore) {
		return invia(configurato(this.scritture, "base-url"), metodo,
				metodo == HttpMethod.PATCH ? JSON_PATCH : MediaType.APPLICATION_JSON, MediaType.APPLICATION_JSON,
				corpo, operatore, PATH_PENDENZA, idA2A, idPendenza);
	}

	private RispostaPendenze stampa(Object corpo, String operatore, String path, Object... variabili) {
		return invia(configurato(this.stampe, "v3-base-url"), HttpMethod.POST, MediaType.APPLICATION_JSON,
				MediaType.APPLICATION_PDF, corpo, operatore, path, variabili);
	}

	private static RestClient configurato(RestClient client, String proprieta) {
		if (client == null) {
			throw new PendenzeApiSenzaRispostaException(
					"URL di govpay-pendenze-api non configurato (govpay.tracciati.pendenze-api." + proprieta + ")");
		}
		return client;
	}

	private RispostaPendenze invia(RestClient client, HttpMethod metodo, MediaType contenuto, MediaType atteso,
			Object corpo, String operatore, String path, Object... variabili) {
		try {
			RestClient.RequestBodySpec richiesta = client.method(metodo)
					.uri(path, variabili)
					.headers(headers -> impostaOperatore(headers, operatore))
					.contentType(contenuto)
					.accept(atteso, MediaType.APPLICATION_PROBLEM_JSON);
			if (corpo != null) {
				richiesta = richiesta.body(this.objectMapper.writer()
						.with(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
						.writeValueAsBytes(corpo));
			}
			return richiesta.exchange((request, response) -> new RispostaPendenze(response.getStatusCode().value(),
					leggi(response.getBody())));
		} catch (RestClientException e) {
			if (connessioneFallita(e)) {
				throw new PendenzeApiSenzaRispostaException("govpay-pendenze-api non raggiungibile: " + e.getMessage(),
						e);
			}
			throw new PendenzeApiSenzaRispostaException(
					"Esito incerto, l'operazione potrebbe essere stata eseguita: nessuna risposta da govpay-pendenze-api: "
							+ e.getMessage(),
					e);
		}
	}

	/** True se la connessione non e' stata stabilita, quindi la richiesta non e' partita. */
	private static boolean connessioneFallita(Throwable errore) {
		for (Throwable causa = errore; causa != null; causa = causa.getCause()) {
			if (causa instanceof ConnectException || causa instanceof HttpConnectTimeoutException) {
				return true;
			}
		}
		return false;
	}

	private static void impostaOperatore(HttpHeaders headers, String operatore) {
		if (operatore != null && !operatore.isBlank()) {
			headers.set(ON_BEHALF_OF_HEADER, operatore.replaceAll("[\\r\\n]", " "));
		}
	}

	private static byte[] leggi(java.io.InputStream body) throws IOException {
		return body == null ? new byte[0] : body.readAllBytes();
	}
}
