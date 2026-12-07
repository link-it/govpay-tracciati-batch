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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import it.govpay.tracciati.batch.dto.RisultatoStampa;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.PendenzeApiSenzaRispostaException;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class StampaAvvisoServiceTest {

	private static final byte[] PDF = "%PDF-1.7".getBytes(StandardCharsets.US_ASCII);

	private final PendenzeApiClient client = mock(PendenzeApiClient.class);
	private final StampaAvvisoService service = new StampaAvvisoService(this.client);
	private final ObjectNode corpo = JsonMapper.builder().build().createObjectNode();

	private final RichiestaAvviso pendenza = new RichiestaAvviso("APP", "P1", null, null, this.corpo, "D_AV", 1);
	private final RichiestaAvviso documento = new RichiestaAvviso("APP", "P1", "APPDDOC", "CF", this.corpo,
			"D_DOC_DOC", 2);

	@Test
	void senzaDocumentoStampaLaPendenza() {
		when(this.client.stampaPendenza("APP", "P1", this.corpo, "op")).thenReturn(new RispostaPendenze(200, PDF));

		RisultatoStampa esito = this.service.stampa(this.pendenza, "op");

		assertTrue(esito.ok());
		assertEquals("D_AV", esito.nomeFile());
	}

	@Test
	void conDocumentoStampaLaPosizioneDelDebitore() {
		when(this.client.stampaPosizione("APP", "APPDDOC", "CF", this.corpo, "op"))
				.thenReturn(new RispostaPendenze(200, PDF));

		assertTrue(this.service.stampa(this.documento, "op").ok());
	}

	@Test
	void ogniFallimentoEKo() {
		when(this.client.stampaPendenza("APP", "P1", this.corpo, "op"))
				.thenReturn(new RispostaPendenze(422, "{\"detail\":\"marca da bollo\"}".getBytes()))
				.thenReturn(new RispostaPendenze(200, "troncato".getBytes()))
				.thenThrow(new PendenzeApiSenzaRispostaException("non raggiungibile"));

		assertTrue(this.service.stampa(this.pendenza, "op").errore().contains("marca da bollo"));
		assertFalse(this.service.stampa(this.pendenza, "op").ok());
		assertEquals("non raggiungibile", this.service.stampa(this.pendenza, "op").errore());
	}
}
