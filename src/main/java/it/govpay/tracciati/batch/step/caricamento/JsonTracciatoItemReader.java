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

import java.util.ArrayList;
import java.util.List;

import org.springframework.batch.infrastructure.item.ItemReader;

import it.govpay.tracciati.batch.dto.AnnullamentoPendenza;
import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reader di un tracciato in formato JSON: produce le righe di inserimento (ADD) e di
 * annullamento (DEL) e imposta nel {@code bean_dati} il numero totale di ciascun tipo.
 * <p>Le righe di inserimento mantengono tutti i campi e i valori del file, con {@code idDominio}
 * del tracciato.</p>
 * <p>La numerazione delle linee ricalca la procedura legacy: gli ADD hanno {@code linea = indice+1},
 * i DEL proseguono con {@code linea = numAddTotali + indice + 1}.</p>
 */
public class JsonTracciatoItemReader implements ItemReader<RigaTracciato> {

	private final ObjectMapper objectMapper;
	private final List<RigaTracciato> righe = new ArrayList<>();
	private int cursor = 0;

	public JsonTracciatoItemReader(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	/** Legge il contenuto JSON del tracciato e costruisce la coda delle righe. */
	public void bind(Tracciato tracciato, TracciatoPendenza beanDati) {
		this.righe.clear();
		this.cursor = 0;

		JsonNode contenuto = this.objectMapper.reader()
				.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
				.readTree(tracciato.getRawRichiesta());

		List<JsonNode> inserimenti = elementi(contenuto, "inserimenti");
		int numAdd = inserimenti.size();
		for (int i = 0; i < numAdd; i++) {
			ObjectNode pendenza = oggetto(inserimenti.get(i), "inserimenti", i);
			pendenza.put("idDominio", tracciato.getCodDominio());
			RigaTracciato riga = nuovaRiga(i + 1L, TipoOperazione.ADD, pendenza);
			riga.setPendenza(pendenza);
			this.righe.add(riga);
		}

		List<JsonNode> annullamenti = elementi(contenuto, "annullamenti");
		for (int j = 0; j < annullamenti.size(); j++) {
			ObjectNode annullamento = oggetto(annullamenti.get(j), "annullamenti", j);
			RigaTracciato riga = nuovaRiga((long) numAdd + j + 1, TipoOperazione.DEL, annullamento);
			riga.setAnnullamento(this.objectMapper.treeToValue(annullamento, AnnullamentoPendenza.class));
			this.righe.add(riga);
		}

		beanDati.setNumAddTotali(numAdd);
		beanDati.setNumDelTotali(annullamenti.size());
	}

	@Override
	public synchronized RigaTracciato read() {
		if (this.cursor >= this.righe.size()) {
			return null;
		}
		return this.righe.get(this.cursor++);
	}

	private RigaTracciato nuovaRiga(long linea, TipoOperazione tipo, ObjectNode contenuto) {
		RigaTracciato riga = new RigaTracciato();
		riga.setLinea(linea);
		riga.setTipoOperazione(tipo);
		riga.setJsonRichiesta(this.objectMapper.writeValueAsString(contenuto));
		return riga;
	}

	private static List<JsonNode> elementi(JsonNode contenuto, String campo) {
		List<JsonNode> elementi = new ArrayList<>();
		contenuto.path(campo).forEach(elementi::add);
		return elementi;
	}

	private static ObjectNode oggetto(JsonNode elemento, String campo, int indice) {
		if (elemento instanceof ObjectNode oggetto) {
			return oggetto;
		}
		throw new IllegalArgumentException("L'elemento " + indice + " di '" + campo + "' non e' un oggetto JSON");
	}
}
