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

import java.text.MessageFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.batch.infrastructure.item.ItemReader;

import it.govpay.tracciati.batch.dto.AnnullamentoPendenza;
import it.govpay.tracciati.batch.dto.RigaTracciato;
import it.govpay.tracciati.batch.dto.TracciatoPendenza;
import it.govpay.tracciati.batch.entity.TipoOperazione;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.service.TrasformazioneCsvService;
import it.govpay.tracciati.batch.util.CsvTracciatoUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reader di un tracciato in formato CSV. Ogni riga dopo l'intestazione e' trasformata con il
 * template di richiesta, che stabilisce anche se e' un inserimento (predefinito) o un
 * annullamento. La numerazione parte da 1 dalla prima riga dopo l'intestazione.
 *
 * <p>Sono righe non valide: quelle vuote, quelle che il template non trasforma, gli inserimenti di
 * una pendenza gia' inserita da una riga precedente e quelli con un {@code idDominio} diverso da
 * quello del tracciato. Senza {@code idDominio} vale quello del tracciato.</p>
 */
public class CsvTracciatoItemReader implements ItemReader<RigaTracciato> {

	private static final String TRASFORMAZIONE = "TRASFORMAZIONE";

	private final ObjectMapper objectMapper;
	private final TrasformazioneCsvService trasformazioneCsvService;

	private final List<RigaTracciato> righe = new ArrayList<>();
	private int cursor = 0;

	public CsvTracciatoItemReader(ObjectMapper objectMapper, TrasformazioneCsvService trasformazioneCsvService) {
		this.objectMapper = objectMapper;
		this.trasformazioneCsvService = trasformazioneCsvService;
	}

	/** Trasforma tutte le righe del tracciato e imposta i totali del {@code bean_dati}. */
	public void bind(Tracciato tracciato, TracciatoPendenza beanDati, String templateRichiesta) {
		this.righe.clear();
		this.cursor = 0;
		List<String> linee = CsvTracciatoUtils.splitCsv(tracciato.getRawRichiesta(), 1);
		Set<List<String>> inserite = new HashSet<>();
		for (int i = 0; i < linee.size(); i++) {
			RigaTracciato riga = riga(tracciato, templateRichiesta, linee.get(i));
			riga.setLinea(i + 1L);
			scartaSeRipetuta(riga, inserite);
			this.righe.add(riga);
		}
		beanDati.setNumAddTotali(linee.size());
		beanDati.setNumDelTotali(0);
	}

	@Override
	public synchronized RigaTracciato read() {
		return this.cursor < this.righe.size() ? this.righe.get(this.cursor++) : null;
	}

	private RigaTracciato riga(Tracciato tracciato, String template, String linea) {
		RigaTracciato riga = new RigaTracciato();
		riga.setTipoOperazione(TipoOperazione.ADD);
		riga.setJsonRichiesta(linea);
		if (linea.isEmpty()) {
			riga.setErrore("Record vuoto");
			return riga;
		}
		TrasformazioneCsvService.RigaTrasformata trasformata;
		try {
			trasformata = this.trasformazioneCsvService.trasformaRigaCsv(template, linea, tracciato.getCodDominio(),
					tracciato.getCodTipoVersamento());
		} catch (IllegalStateException e) {
			riga.setCodiceScarto(TRASFORMAZIONE);
			riga.setErrore(e.getMessage());
			return riga;
		}
		riga.setJsonRichiesta(trasformata.output());
		if (TipoOperazione.DEL.name().equals(trasformata.tipoOperazione())) {
			riga.setTipoOperazione(TipoOperazione.DEL);
		} else if (trasformata.tipoOperazione() != null
				&& !TipoOperazione.ADD.name().equals(trasformata.tipoOperazione())) {
			riga.setErrore("Tipo operazione non supportato: " + trasformata.tipoOperazione());
			return riga;
		}
		ObjectNode contenuto = oggetto(trasformata.output());
		if (contenuto == null) {
			riga.setErrore("Il risultato del template non e' un oggetto JSON valido");
		} else if (riga.getTipoOperazione() == TipoOperazione.DEL) {
			riga.setAnnullamento(annullamento(contenuto));
		} else {
			riga.setPendenza(contenuto);
			verificaDominio(riga, tracciato.getCodDominio());
		}
		return riga;
	}

	private ObjectNode oggetto(String json) {
		try {
			return this.objectMapper.reader()
					.with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
					.readTree(json) instanceof ObjectNode oggetto ? oggetto : null;
		} catch (JacksonException e) {
			return null;
		}
	}

	private static AnnullamentoPendenza annullamento(ObjectNode contenuto) {
		AnnullamentoPendenza annullamento = new AnnullamentoPendenza();
		annullamento.setIdA2A(testo(contenuto, "idA2A"));
		annullamento.setIdPendenza(testo(contenuto, "idPendenza"));
		annullamento.setMotivoAnnullamento(
				"Pendenza annullata in data " + LocalDate.now() + " tramite caricamento massivo.");
		return annullamento;
	}

	private static void verificaDominio(RigaTracciato riga, String codDominio) {
		String indicato = testo(riga.getPendenza(), "idDominio");
		if (indicato == null || indicato.isBlank()) {
			riga.getPendenza().put("idDominio", codDominio);
		} else if (!indicato.equals(codDominio)) {
			riga.setErrore(MessageFormat.format(
					"Il dominio della riga [{0}] e'' diverso dal dominio del tracciato [{1}]", indicato, codDominio));
		}
	}

	private static void scartaSeRipetuta(RigaTracciato riga, Set<List<String>> inserite) {
		if (!riga.isValida() || riga.getTipoOperazione() != TipoOperazione.ADD) {
			return;
		}
		String idA2A = testo(riga.getPendenza(), "idA2A");
		String idPendenza = testo(riga.getPendenza(), "idPendenza");
		if (idA2A != null && idPendenza != null && !inserite.add(List.of(idA2A, idPendenza))) {
			riga.setErrore("Pendenza [IdA2A:" + idA2A + ", IdPendenza:" + idPendenza
					+ "], e' duplicata all'interno del tracciato.");
		}
	}

	private static String testo(ObjectNode oggetto, String campo) {
		JsonNode valore = oggetto.path(campo);
		return valore.isString() ? valore.asString() : null;
	}
}
