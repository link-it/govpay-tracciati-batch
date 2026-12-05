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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import it.govpay.tracciati.batch.dto.RisultatoStampa;
import it.govpay.tracciati.batch.pendenze.PendenzeApiClient;
import it.govpay.tracciati.batch.pendenze.RispostaPendenze;

/**
 * Richiede un avviso PDF a {@code govpay-pendenze-api}, una sola volta: qualsiasi fallimento e'
 * l'esito negativo della stampa. Il singolo avviso non e' salvato.
 */
@Service
public class StampaAvvisoService {

	private static final Logger log = LoggerFactory.getLogger(StampaAvvisoService.class);
	private static final byte[] FIRMA_PDF = "%PDF".getBytes(StandardCharsets.US_ASCII);
	private static final int MAX_DETTAGLIO = 1000;

	private final PendenzeApiClient client;

	public StampaAvvisoService(PendenzeApiClient client) {
		this.client = client;
	}

	public RisultatoStampa stampa(RichiestaAvviso richiesta, String operatore) {
		try {
			RispostaPendenze risposta = richiesta.idPosizioneDebitoria() == null
					? this.client.stampaPendenza(richiesta.idA2A(), richiesta.idPendenza(),
							richiesta.personalizzazione(), operatore)
					: this.client.stampaPosizione(richiesta.idA2A(), richiesta.idPosizioneDebitoria(),
							richiesta.idDebitore(), richiesta.personalizzazione(), operatore);
			if (!risposta.ok()) {
				return ko(richiesta, "risposta " + risposta.stato() + " di govpay-pendenze-api: " + dettaglio(risposta));
			}
			if (!isPdf(risposta.body())) {
				return ko(richiesta, "la risposta di govpay-pendenze-api non e' un PDF");
			}
			return RisultatoStampa.ok(risposta.body(), richiesta.nomeFile());
		} catch (RuntimeException e) {
			return ko(richiesta, e.getMessage());
		}
	}

	private static RisultatoStampa ko(RichiestaAvviso richiesta, String errore) {
		log.warn("Avviso {} (IdA2A:{}, IdPendenza:{}) non stampato: {}", richiesta.nomeFile(), richiesta.idA2A(),
				richiesta.idPendenza(), errore);
		return RisultatoStampa.ko(errore);
	}

	private static String dettaglio(RispostaPendenze risposta) {
		String corpo = risposta.body() == null ? "" : new String(risposta.body(), StandardCharsets.UTF_8);
		return corpo.length() > MAX_DETTAGLIO ? corpo.substring(0, MAX_DETTAGLIO) : corpo;
	}

	private static boolean isPdf(byte[] corpo) {
		return corpo != null && corpo.length >= FIRMA_PDF.length
				&& Arrays.equals(corpo, 0, FIRMA_PDF.length, FIRMA_PDF, 0, FIRMA_PDF.length);
	}
}
