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
 * Client delle scritture v2 di {@code govpay-pendenze-api}, chiamate con l'utenza del batch per
 * conto dell'applicazione {@code idA2A}. L'operatore che ha caricato il tracciato e' indicato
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

	private final ObjectMapper objectMapper;
	private final boolean configurato;
	private final RestClient restClient;

	public PendenzeApiClient(ObjectMapper objectMapper,
			@Value("${govpay.tracciati.pendenze-api.base-url:}") String baseUrl,
			@Value("${govpay.tracciati.pendenze-api.username:}") String username,
			@Value("${govpay.tracciati.pendenze-api.password:}") String password,
			@Value("${govpay.tracciati.pendenze-api.connect-timeout-ms:10000}") int connectTimeoutMs,
			@Value("${govpay.tracciati.pendenze-api.read-timeout-ms:60000}") int readTimeoutMs) {
		this.objectMapper = objectMapper;
		this.configurato = !baseUrl.isBlank();
		HttpClient httpClient = HttpClient.newBuilder()
				.version(HttpClient.Version.HTTP_1_1)
				.connectTimeout(Duration.ofMillis(connectTimeoutMs))
				.build();
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
		RestClient.Builder builder = RestClient.builder().requestFactory(requestFactory);
		if (this.configurato) {
			builder.baseUrl(baseUrl);
		}
		if (!username.isBlank()) {
			builder.defaultHeaders(headers -> headers.setBasicAuth(username, password));
		}
		this.restClient = builder.build();
	}

	/** Inserimento o aggiornamento: {@code PUT /pendenze/{idA2A}/{idPendenza}}. */
	public RispostaPendenze put(String idA2A, String idPendenza, ObjectNode pendenza, String operatore) {
		return invia(HttpMethod.PUT, idA2A, idPendenza, pendenza, operatore);
	}

	/** Modifica parziale: {@code PATCH /pendenze/{idA2A}/{idPendenza}}. */
	public RispostaPendenze patch(String idA2A, String idPendenza, List<ObjectNode> operazioni, String operatore) {
		return invia(HttpMethod.PATCH, idA2A, idPendenza, operazioni, operatore);
	}

	private RispostaPendenze invia(HttpMethod metodo, String idA2A, String idPendenza, Object corpo,
			String operatore) {
		if (!this.configurato) {
			throw new PendenzeApiSenzaRispostaException(
					"URL di govpay-pendenze-api non configurato (govpay.tracciati.pendenze-api.base-url)");
		}
		byte[] json = this.objectMapper.writer()
				.with(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
				.writeValueAsBytes(corpo);
		try {
			return this.restClient.method(metodo)
					.uri(PATH_PENDENZA, idA2A, idPendenza)
					.headers(headers -> impostaOperatore(headers, operatore))
					.contentType(metodo == HttpMethod.PATCH ? JSON_PATCH : MediaType.APPLICATION_JSON)
					.accept(MediaType.APPLICATION_JSON, MediaType.APPLICATION_PROBLEM_JSON)
					.body(json)
					.exchange((request, response) -> new RispostaPendenze(response.getStatusCode().value(),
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
