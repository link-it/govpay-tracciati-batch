package it.govpay.tracciati.batch.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import it.govpay.tracciati.batch.entity.TipoVersamento;
import it.govpay.tracciati.batch.repository.TipoVersamentoRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class CompletamentoPendenzaTest {

	private static final Set<String> CENSITI = Set.of("BOLLOT", "IMU", "SPONTANEO");

	private final JsonMapper mapper = JsonMapper.builder()
			.enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
	private CompletamentoPendenza completamento;

	@BeforeEach
	void prepara() {
		TipoVersamentoRepository repository = mock(TipoVersamentoRepository.class);
		when(repository.findByCodTipoVersamento(anyString())).thenAnswer(i -> CENSITI.contains(i.<String>getArgument(0))
				? Optional.of(new TipoVersamento())
				: Optional.empty());
		this.completamento = new CompletamentoPendenza(repository, "SPONTANEO", "ALTRO");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"{'voci':[{'hashDocumento':'h','tipoBollo':'01','provinciaResidenza':'RM','codEntrata':'IMU'}]}|BOLLOT",
			"{'voci':[{'hashDocumento':'h','codEntrata':'IMU'}]}|IMU",
			"{'voci':[{'codEntrata':'IMU'},{'codEntrata':'TARI'}]}|IMU",
			"{'voci':[{'codEntrata':'TARI'}]}|ALTRO",
			"{'voci':[{'ibanAccredito':'IT00'}]}|SPONTANEO",
			"{'idTipoPendenza':null,'voci':[{'codEntrata':'IMU'}]}|IMU",
			"{'idTipoPendenza':'TARI','voci':[{'codEntrata':'IMU'}]}|TARI" })
	void tipoPendenza(String riga, String atteso) {
		assertEquals(atteso, completa(riga).path("idTipoPendenza").asString());
	}

	@Test
	void senzaVociIlTipoNonEValorizzato() {
		assertFalse(completa("{'voci':[]}").has("idTipoPendenza"));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"{}|F|ANONIMO|ANONIMO",
			"{'soggettoPagatore':null}|F|ANONIMO|ANONIMO",
			"{'soggettoPagatore':{'identificativo':'12345678901'}}|G|12345678901|ANONIMO",
			"{'soggettoPagatore':{'identificativo':'RSSMRA30A01H501I','anagrafica':'Mario'}}|F|RSSMRA30A01H501I|Mario",
			"{'soggettoPagatore':{'tipo':'G','identificativo':' ','anagrafica':'Ditta'}}|G|ANONIMO|Ditta",
			"{'soggettoPagatore':{'tipo':'F','identificativo':'12345678901','anagrafica':''}}|F|12345678901|ANONIMO" })
	void soggettoPagatore(String riga, String tipo, String identificativo, String anagrafica) {
		JsonNode soggetto = completa(riga).path("soggettoPagatore");

		assertEquals(tipo, soggetto.path("tipo").asString());
		assertEquals(identificativo, soggetto.path("identificativo").asString());
		assertEquals(anagrafica, soggetto.path("anagrafica").asString());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"{'voci':[{'importo':0.10},{'importo':0.20}]}|0.30",
			"{'voci':[{'importo':12345678.90},{'importo':0.01}]}|12345678.91",
			"{'importo':null,'voci':[{'importo':5}]}|5",
			"{'importo':9.99,'voci':[{'importo':5}]}|9.99",
			"{'importo':null,'voci':[{'importo':'10.50'},{'importo':2}]}|12.50" })
	void importo(String riga, BigDecimal atteso) {
		assertEquals(0, atteso.compareTo(completa(riga).path("importo").decimalValue()));
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{'voci':[]}", "{'voci':[{'importo':1},{}]}", "{'voci':[{'importo':'x'}]}" })
	void importoNonCalcolabileNonEValorizzato(String riga) {
		assertFalse(completa(riga).has("importo"));
	}

	private ObjectNode completa(String riga) {
		ObjectNode pendenza = (ObjectNode) this.mapper.readTree(riga.replace('\'', '"'));
		this.completamento.completa(pendenza);
		return pendenza;
	}
}
