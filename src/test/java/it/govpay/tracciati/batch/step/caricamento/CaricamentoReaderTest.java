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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;

import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.service.TrasformazioneCsvService;
import it.govpay.tracciati.batch.util.CsvTracciatoUtils;
import tools.jackson.databind.DeserializationFeature;
import it.govpay.tracciati.batch.repository.DominioAnagraficaRepository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class CaricamentoReaderTest {

	private final ObjectMapper objectMapper = JsonMapper.builder()
			.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
			.build();

	@Test
	void csvUtilsContaESplittaLinee() {
		byte[] raw = "header\nriga1\nriga2\n".getBytes(StandardCharsets.UTF_8);
		assertEquals(3, CsvTracciatoUtils.countLines(raw));
		List<String> senzaHeader = CsvTracciatoUtils.splitCsv(raw, 1);
		assertEquals(2, senzaHeader.size());
		assertEquals("riga1", senzaHeader.get(0));
		assertEquals("riga2", senzaHeader.get(1));
	}

	@Test
	void jsonReaderProduceAddEDelEImpostaITotali() {
		String json = "{\"inserimenti\":[{\"idA2A\":\"A\",\"idPendenza\":\"P1\",\"importo\":10.10,"
				+ "\"idDominio\":\"ALTRO\",\"campoNonPrevisto\":\"y\",\"dataScadenza\":\"2026-12-31\"},"
				+ "{\"idA2A\":\"A\",\"idPendenza\":\"P2\",\"importo\":12345678901234567.89}],"
				+ "\"annullamenti\":[{\"idA2A\":\"A\",\"idPendenza\":\"P1\",\"motivoAnnullamento\":\"x\"}]}";
		Tracciato tracciato = Tracciato.builder()
				.codDominio("DOM01")
				.rawRichiesta(json.getBytes(StandardCharsets.UTF_8))
				.build();
		TracciatoPendenza beanDati = new TracciatoPendenza();

		JsonTracciatoItemReader reader = new JsonTracciatoItemReader(this.objectMapper);
		reader.bind(tracciato, beanDati);

		RigaTracciato r1 = reader.read();
		RigaTracciato r2 = reader.read();
		RigaTracciato r3 = reader.read();
		assertNull(reader.read());

		assertEquals(2, beanDati.getNumAddTotali());
		assertEquals(1, beanDati.getNumDelTotali());
		assertEquals(TipoOperazione.ADD, r1.getTipoOperazione());
		assertEquals(1L, r1.getLinea());
		assertEquals("DOM01", r1.getPendenza().path("idDominio").asString());
		assertEquals("y", r1.getPendenza().path("campoNonPrevisto").asString());
		assertEquals("2026-12-31", r1.getPendenza().path("dataScadenza").asString());
		assertEquals(0, new java.math.BigDecimal("12345678901234567.89")
				.compareTo(r2.getPendenza().path("importo").decimalValue()));
		assertEquals(TipoOperazione.DEL, r3.getTipoOperazione());
		assertEquals(3L, r3.getLinea());
		assertEquals("P1", r3.getAnnullamento().getIdPendenza());
	}

	@Test
	void csvReaderTrasformaRigaConTemplateFreemarker() {
		String template = "{\"idPendenza\":\"${lineaCsvRichiesta}\",\"importo\":1.00}";
		String templateBase64 = Base64.getEncoder().encodeToString(template.getBytes(StandardCharsets.UTF_8));
		byte[] csv = "intestazione\nABC123\n".getBytes(StandardCharsets.UTF_8);

		Tracciato tracciato = Tracciato.builder().codDominio("DOM01").codTipoVersamento("TARI")
				.rawRichiesta(csv).build();
		TracciatoPendenza beanDati = new TracciatoPendenza();
		beanDati.setLineaElaborazioneAdd(1); // salta intestazione

		CsvTracciatoItemReader reader = new CsvTracciatoItemReader(this.objectMapper, new TrasformazioneCsvService(mock(DominioAnagraficaRepository.class)));
		reader.bind(tracciato, beanDati, templateBase64);

		RigaTracciato r = reader.read();
		assertNull(reader.read());
		assertNotNull(r);
		assertEquals(TipoOperazione.ADD, r.getTipoOperazione());
		assertEquals(1L, r.getLinea());
		assertEquals("ABC123", r.getPendenza().path("idPendenza").asString());
		assertEquals("DOM01", r.getPendenza().path("idDominio").asString());
	}

	@Test
	void csvReaderClassificaLeRighe() {
		String template = "<#assign c = lineaCsvRichiesta?split(\";\")>"
				+ "<#if c[0] == \"DEL\"><#assign x = context?api.put(\"tipoOperazione\", \"DEL\")!/></#if>"
				+ "<#if c[0] == \"STOP\"><#stop \"riga rifiutata\"></#if>"
				+ "<#if c[0] == \"ROTTO\">{<#else>{\"idA2A\":\"A\",\"idPendenza\":\"${c[1]}\""
				+ "<#if c[2]??>,\"idDominio\":\"${c[2]}\"</#if>}</#if>";
		byte[] csv = ("h\nADD;P1\nDEL;P1\nADD;P1\nADD;P2;ALTRO\nADD;P3;DOM01\nSTOP\nROTTO\n\nADD;P4\n")
				.getBytes(StandardCharsets.UTF_8);
		TracciatoPendenza beanDati = new TracciatoPendenza();
		CsvTracciatoItemReader reader = new CsvTracciatoItemReader(this.objectMapper,
				new TrasformazioneCsvService(mock(DominioAnagraficaRepository.class)));

		reader.bind(Tracciato.builder().codDominio("DOM01").rawRichiesta(csv).build(), beanDati,
				Base64.getEncoder().encodeToString(template.getBytes(StandardCharsets.UTF_8)));
		List<RigaTracciato> righe = new java.util.ArrayList<>();
		RigaTracciato riga;
		while ((riga = reader.read()) != null) {
			righe.add(riga);
		}

		assertEquals(9, beanDati.getNumAddTotali());
		assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L), righe.stream().map(RigaTracciato::getLinea).toList());
		assertEquals(List.of(true, true, false, false, true, false, false, false, true),
				righe.stream().map(RigaTracciato::isValida).toList());
		assertEquals(TipoOperazione.DEL, righe.get(1).getTipoOperazione());
		assertTrue(righe.get(1).getAnnullamento().getMotivoAnnullamento().startsWith("Pendenza annullata in data "));
		assertTrue(righe.get(2).getErrore().contains("duplicata"));
		assertTrue(righe.get(3).getErrore().contains("diverso dal dominio"));
		assertEquals("DOM01", righe.get(4).getPendenza().path("idDominio").asString());
		assertEquals("TRASFORMAZIONE", righe.get(5).getCodiceScarto());
		assertTrue(righe.get(5).getErrore().contains("riga rifiutata"));
		assertTrue(righe.get(6).getErrore().contains("JSON"));
		assertEquals("Record vuoto", righe.get(7).getErrore());
	}

	@Test
	void processorMarcaRigaNonValida() {
		CaricamentoItemProcessor processor = new CaricamentoItemProcessor();

		RigaTracciato valida = new RigaTracciato();
		valida.setTipoOperazione(TipoOperazione.ADD);
		valida.setPendenza(this.objectMapper.createObjectNode().put("idA2A", "A").put("idPendenza", "P1"));
		assertTrue(processor.process(valida).isValida());

		RigaTracciato invalida = new RigaTracciato();
		invalida.setTipoOperazione(TipoOperazione.ADD);
		invalida.setPendenza(this.objectMapper.createObjectNode().put("idA2A", "A"));
		RigaTracciato esito = processor.process(invalida);
		assertNotNull(esito.getErrore());
	}
}
