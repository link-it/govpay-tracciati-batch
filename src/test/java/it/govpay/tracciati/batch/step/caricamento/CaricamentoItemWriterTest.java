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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.batch.infrastructure.item.Chunk;

import it.govpay.tracciati.batch.dto.AnnullamentoPendenza;
import it.govpay.tracciati.batch.dto.EsitoCaricamento;
import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.pendenze.PendenzeApiSenzaRispostaException;
import it.govpay.tracciati.batch.repository.OperazioneRepository;
import it.govpay.tracciati.batch.service.CaricamentoService;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CaricamentoItemWriterTest {

	private final CaricamentoService caricamentoService = mock(CaricamentoService.class);
	private final OperazioneRepository operazioneRepository = mock(OperazioneRepository.class);

	private CaricamentoItemWriter nuovoWriter(Tracciato tracciato) {
		when(this.operazioneRepository.findByIdTracciatoAndLineaElaborazione(any(), any())).thenReturn(Optional.empty());
		when(this.operazioneRepository.save(any(Operazione.class))).thenAnswer(inv -> inv.getArgument(0));
		CaricamentoItemWriter writer = new CaricamentoItemWriter(this.caricamentoService, this.operazioneRepository,
				JsonMapper.builder().build());
		writer.bind(tracciato);
		return writer;
	}

	@Test
	void addValidaRegistraOperazioneOk() throws Exception {
		Tracciato tracciato = Tracciato.builder().id(1L).codDominio("DOM01").build();

		ObjectNode pendenza = JsonMapper.builder().build().createObjectNode().put("idPendenza", "P1");
		RigaTracciato riga = new RigaTracciato();
		riga.setLinea(1L);
		riga.setTipoOperazione(TipoOperazione.ADD);
		riga.setPendenza(pendenza);
		riga.setJsonRichiesta("{}");

		when(this.caricamentoService.caricaPendenza(eq(pendenza), eq(tracciato)))
				.thenReturn(EsitoCaricamento.builder()
						.stato(StatoOperazione.ESEGUITO_OK)
						.idVersamento(5L)
						.codVersamentoEnte("P1")
						.build());

		List<StatoOperazione> stati = new ArrayList<>();
		CaricamentoItemWriter writer = nuovoWriter(tracciato);
		when(this.operazioneRepository.save(any(Operazione.class))).thenAnswer(inv -> {
			stati.add(inv.<Operazione>getArgument(0).getStato());
			return inv.getArgument(0);
		});
		writer.write(new Chunk<>(List.of(riga)));

		// esito non noto prima della chiamata, poi l'esito ottenuto
		assertEquals(List.of(StatoOperazione.ESEGUITO_KO, StatoOperazione.ESEGUITO_OK), stati);
	}

	@Test
	void erroreImprevistoRegistraKo() {
		Tracciato tracciato = Tracciato.builder().id(1L).codDominio("DOM01").build();
		RigaTracciato riga = new RigaTracciato();
		riga.setLinea(1L);
		riga.setTipoOperazione(TipoOperazione.ADD);
		riga.setPendenza(JsonMapper.builder().build().createObjectNode().put("idPendenza", "P1"));
		when(this.caricamentoService.caricaPendenza(any(), any())).thenThrow(new IllegalStateException("guasto"));
		List<String> dettagli = new ArrayList<>();
		CaricamentoItemWriter writer = nuovoWriter(tracciato);
		when(this.operazioneRepository.save(any(Operazione.class))).thenAnswer(inv -> {
			dettagli.add(inv.<Operazione>getArgument(0).getDettaglioEsito());
			return inv.getArgument(0);
		});

		writer.write(new Chunk<>(List.of(riga)));

		assertEquals(2, dettagli.size());
		assertEquals("Errore imprevisto, l'operazione potrebbe essere stata eseguita: guasto", dettagli.get(1));
	}

	@Test
	void rigaNonValidaRegistraKoSenzaChiamareIlServizio() throws Exception {
		Tracciato tracciato = Tracciato.builder().id(1L).codDominio("DOM01").build();

		RigaTracciato riga = new RigaTracciato();
		riga.setLinea(1L);
		riga.setTipoOperazione(TipoOperazione.ADD);
		riga.setPendenza(JsonMapper.builder().build().createObjectNode());
		riga.setErrore("idPendenza obbligatorio");

		CaricamentoItemWriter writer = nuovoWriter(tracciato);
		writer.write(new Chunk<>(List.of(riga)));

		verify(this.caricamentoService, times(0)).caricaPendenza(any(), any());
		verify(this.operazioneRepository, times(1)).save(any(Operazione.class));
	}

	@Test
	void esitoRegistratoNelFormatoDelTracciato() {
		Tracciato tracciato = Tracciato.builder().id(1L).codDominio("DOM01").build();
		AnnullamentoPendenza annullamento = new AnnullamentoPendenza();
		annullamento.setIdA2A("APP");
		annullamento.setIdPendenza("P9");
		RigaTracciato riga = new RigaTracciato();
		riga.setLinea(4L);
		riga.setTipoOperazione(TipoOperazione.DEL);
		riga.setAnnullamento(annullamento);
		when(this.caricamentoService.annullaPendenza(any(), any())).thenThrow(new PendenzeApiSenzaRispostaException("muta"));
		List<String> risposte = new ArrayList<>();
		CaricamentoItemWriter writer = nuovoWriter(tracciato);
		when(this.operazioneRepository.save(any(Operazione.class))).thenAnswer(inv -> {
			risposte.add(new String(inv.<Operazione>getArgument(0).getDatiRisposta(), StandardCharsets.UTF_8));
			return inv.getArgument(0);
		});

		writer.write(new Chunk<>(List.of(riga)));

		assertEquals("{\"idA2A\":\"APP\",\"idPendenza\":\"P9\",\"tipoOperazione\":\"DEL\",\"stato\":\"SCARTATO\","
				+ "\"esito\":\"DEL_KO\",\"descrizioneEsito\":\"muta\",\"numero\":4,\"dati\":{\"categoria\":\"INTERNO\","
				+ "\"codice\":\"500000\",\"descrizione\":\"Errore Interno\",\"dettaglio\":\"muta\"}}", risposte.get(1));
	}
}
