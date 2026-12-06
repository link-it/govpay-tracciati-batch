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
package it.govpay.tracciati.batch.step.caricamento;

import java.nio.charset.StandardCharsets;

import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.OperazioneTracciatoV3;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Registra in {@code operazioni} l'esito di ogni operazione di un tracciato v3, una riga per
 * linea: registrare di nuovo una linea aggiorna la riga. La risposta registrata e'
 * {@code {id, tipo, idA2A, numero, stato, esito, descrizioneEsito, dati}}, dove {@code dati} e' il
 * corpo della risposta di pendenze-api o il motivo del rifiuto.
 */
class RegistroOperazioniV3 {

	private static final int MAX_DETTAGLIO = 255;

	private final OperazioneRepository operazioneRepository;
	private final ObjectMapper objectMapper;
	private final Tracciato tracciato;

	RegistroOperazioniV3(OperazioneRepository operazioneRepository, ObjectMapper objectMapper, Tracciato tracciato) {
		this.operazioneRepository = operazioneRepository;
		this.objectMapper = objectMapper;
		this.tracciato = tracciato;
	}

	void registra(OperazioneTracciatoV3 operazione, EsitoCaricamento esito) {
		Operazione riga = this.operazioneRepository
				.findByIdTracciatoAndLineaElaborazione(this.tracciato.getId(), operazione.getLinea())
				.orElseGet(Operazione::new);
		riga.setIdTracciato(this.tracciato.getId());
		riga.setLineaElaborazione(operazione.getLinea());
		riga.setTipoOperazione(tipo(operazione));
		riga.setStato(esito.getStato());
		riga.setCodDominio(this.tracciato.getCodDominio());
		if (operazione.getJsonRichiesta() != null) {
			riga.setDatiRichiesta(operazione.getJsonRichiesta().getBytes(StandardCharsets.UTF_8));
		}
		riga.setDatiRisposta(datiRisposta(operazione, esito));
		riga.setDettaglioEsito(tronca(esito.getDettaglioEsito()));
		riga.setCodVersamentoEnte(operazione.getIdPendenza());
		this.operazioneRepository.save(riga);
	}

	/** Un'operazione senza un tipo noto e' registrata come non valida. */
	private static TipoOperazione tipo(OperazioneTracciatoV3 operazione) {
		return operazione.getTipo() == null ? TipoOperazione.N_V : operazione.getTipo();
	}

	private byte[] datiRisposta(OperazioneTracciatoV3 operazione, EsitoCaricamento esito) {
		ObjectNode risposta = this.objectMapper.createObjectNode();
		risposta.put("id", operazione.getId());
		risposta.put("tipo", operazione.getTipo() == null ? "NON_VALIDA" : operazione.getTipo().name());
		risposta.put("idA2A", operazione.getIdA2A());
		risposta.put("numero", operazione.getLinea());
		risposta.put("stato", esito.getStato() == StatoOperazione.ESEGUITO_OK ? "ESEGUITO" : "SCARTATO");
		risposta.put("esito", codiceEsito(operazione, esito));
		risposta.put("descrizioneEsito", esito.getDettaglioEsito());
		if (esito.getDati() != null) {
			risposta.set("dati", this.objectMapper.valueToTree(esito.getDati()));
		}
		return this.objectMapper.writer().with(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
				.writeValueAsBytes(risposta);
	}

	/** Codice dello scarto se presente, altrimenti {@code <tipo>_OK} o {@code <tipo>_KO}. */
	private static String codiceEsito(OperazioneTracciatoV3 operazione, EsitoCaricamento esito) {
		if (esito.getEsito() != null) {
			return esito.getEsito();
		}
		String tipo = operazione.getTipo() == null ? "NON_VALIDA" : operazione.getTipo().name();
		return tipo + (esito.getStato() == StatoOperazione.ESEGUITO_OK ? "_OK" : "_KO");
	}

	private static String tronca(String dettaglio) {
		if (dettaglio == null) {
			return null;
		}
		return dettaglio.length() > MAX_DETTAGLIO ? dettaglio.substring(0, MAX_DETTAGLIO) : dettaglio;
	}
}
