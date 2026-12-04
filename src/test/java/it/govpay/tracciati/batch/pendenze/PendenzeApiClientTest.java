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

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class PendenzeApiClientTest {

	@Test
	void connessioneRifiutata() throws IOException {
		int porta;
		try (ServerSocket socket = new ServerSocket(0)) {
			porta = socket.getLocalPort();
		}

		assertTrue(messaggio("http://127.0.0.1:" + porta + "/v2")
				.startsWith("govpay-pendenze-api non raggiungibile"));
	}

	@Test
	void urlNonConfigurato() {
		assertTrue(messaggio("").startsWith("URL di govpay-pendenze-api non configurato"));
	}

	private static String messaggio(String url) {
		JsonMapper mapper = JsonMapper.builder().build();
		PendenzeApiClient client = new PendenzeApiClient(mapper, url, url, "", "", 2000, 2000);
		return assertThrows(PendenzeApiSenzaRispostaException.class,
				() -> client.put("APP", "P1", mapper.createObjectNode(), null)).getMessage();
	}
}
