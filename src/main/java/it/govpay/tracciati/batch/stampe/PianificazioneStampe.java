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

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import it.govpay.tracciati.batch.repository.VersamentoRepository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Stabilisce quali avvisi richiedere per un tracciato e i nomi dei PDF: uno per documento e
 * debitore, uno per ogni pendenza senza documento. Una pendenza e' in un documento se la riga
 * del tracciato indica come {@code documento.identificativo} il codice salvato sul database.
 * Documenti diversi con lo stesso codice sono distinti nel nome da un progressivo, in ordine di
 * linea. Lingua secondaria e testi sono quelli salvati nella prima pendenza del documento, per
 * numero rata.
 */
@Component
public class PianificazioneStampe {

	private static final Logger log = LoggerFactory.getLogger(PianificazioneStampe.class);
	private static final String LINGUA = "linguaSecondaria";
	private static final String SOLO_ITALIANO = "false";

	private final VersamentoRepository versamentoRepository;
	private final ObjectMapper objectMapper;

	public PianificazioneStampe(VersamentoRepository versamentoRepository, ObjectMapper objectMapper) {
		this.versamentoRepository = versamentoRepository;
		this.objectMapper = objectMapper;
	}

	private record Pendenza(long linea, String idA2A, String idPendenza, String numeroAvviso, String codDominio,
			String documento, String idDebitore, int numeroRata, String proprieta) {
	}

	@Transactional(readOnly = true)
	public PianoStampe pianifica(Long idTracciato) {
		int senzaAvviso = 0;
		int nonTrovate = 0;
		Map<List<String>, List<Pendenza>> gruppi = new LinkedHashMap<>();
		for (Object[] riga : this.versamentoRepository.findAvvisiTracciato(idTracciato)) {
			if (riga[1] == null) {
				log.warn("Tracciato {}, linea {}: pendenza inserita non trovata", idTracciato, riga[0]);
				nonTrovate++;
				continue;
			}
			Pendenza pendenza = pendenza(riga);
			if (pendenza.numeroAvviso() == null) {
				senzaAvviso++;
			}
			List<String> chiave = pendenza.documento() != null
					? List.of(pendenza.idA2A(), pendenza.codDominio(), pendenza.documento(),
							String.valueOf(pendenza.idDebitore()))
					: List.of(pendenza.idA2A(), pendenza.idPendenza());
			gruppi.computeIfAbsent(chiave, k -> new ArrayList<>()).add(pendenza);
		}

		List<RichiestaAvviso> richieste = new ArrayList<>();
		Map<Long, String> documenti = new HashMap<>();
		Set<String> nomiDocumento = new HashSet<>();
		for (List<Pendenza> gruppo : gruppi.values()) {
			Pendenza primaLinea = gruppo.get(0);
			String documento = primaLinea.documento() == null ? null : documentoNelNome(primaLinea, nomiDocumento);
			if (documento != null) {
				gruppo.forEach(p -> documenti.put(p.linea(), documento));
			}
			List<Pendenza> conAvviso = gruppo.stream().filter(p -> p.numeroAvviso() != null).toList();
			if (!conAvviso.isEmpty()) {
				richieste.add(richiesta(conAvviso, documento));
			}
		}
		return new PianoStampe(richieste, senzaAvviso, nonTrovate, documenti);
	}

	/** Codice del documento come compare nel nome del PDF, distinto da quelli gia' assegnati. */
	private static String documentoNelNome(Pendenza pendenza, Set<String> assegnati) {
		String nome = pendenza.documento();
		for (int progressivo = 2; !assegnati.add(pendenza.codDominio() + "_" + nome); progressivo++) {
			nome = pendenza.documento() + "_" + progressivo;
		}
		return nome;
	}

	private RichiestaAvviso richiesta(List<Pendenza> gruppo, String documento) {
		Pendenza prima = gruppo.stream()
				.min(Comparator.comparingInt(Pendenza::numeroRata).thenComparingLong(Pendenza::linea))
				.orElseThrow();
		return new RichiestaAvviso(prima.idA2A(), prima.idPendenza(),
				documento != null ? prima.idA2A() + prima.codDominio() + prima.documento() : null,
				documento != null ? prima.idDebitore() : null,
				personalizzazione(prima),
				documento != null ? prima.codDominio() + "_DOC_" + documento
						: prima.codDominio() + "_" + prima.numeroAvviso(),
				gruppo.size());
	}

	private ObjectNode personalizzazione(Pendenza pendenza) {
		ObjectNode corpo = this.objectMapper.createObjectNode();
		if (pendenza.proprieta() == null || pendenza.proprieta().isBlank()) {
			return corpo;
		}
		JsonNode proprieta;
		try {
			proprieta = this.objectMapper.readTree(pendenza.proprieta());
		} catch (JacksonException e) {
			log.warn("Pendenza [IdA2A:{}, IdPendenza:{}]: proprieta non leggibili, avviso senza personalizzazioni",
					pendenza.idA2A(), pendenza.idPendenza());
			return corpo;
		}
		copia(proprieta, "informativaImportoAvviso", corpo, "informativaImporto");
		String lingua = proprieta.path(LINGUA).asString(null);
		if (lingua != null && !SOLO_ITALIANO.equalsIgnoreCase(lingua)) {
			corpo.put(LINGUA, lingua);
			copia(proprieta, "linguaSecondariaCausale", corpo, "causaleTradotta");
			copia(proprieta, "linguaSecondariaInformativaImportoAvviso", corpo, "informativaImportoTradotta");
		}
		return corpo;
	}

	private static void copia(JsonNode origine, String campo, ObjectNode destinazione, String nome) {
		JsonNode valore = origine.path(campo);
		if (valore.isString()) {
			destinazione.put(nome, valore.asString());
		}
	}

	private Pendenza pendenza(Object[] riga) {
		return new Pendenza(((Number) riga[0]).longValue(), testo(riga[2]), testo(riga[3]), testo(riga[4]),
				testo(riga[5]), documento(((Number) riga[0]).longValue(), testo(riga[6]), riga[10]), testo(riga[7]),
				riga[8] == null ? 0 : ((Number) riga[8]).intValue(), testo(riga[9]));
	}

	/** Il codice del documento della pendenza, se e' quello indicato nella riga; altrimenti null. */
	private String documento(long linea, String codDocumento, Object datiRichiesta) {
		if (codDocumento == null || datiRichiesta == null) {
			return null;
		}
		try {
			String indicato = this.objectMapper.readTree(byteArray(datiRichiesta))
					.path("documento").path("identificativo").asString(null);
			return codDocumento.equals(indicato) ? codDocumento : null;
		} catch (JacksonException e) {
			log.warn("Linea {}: richiesta non leggibile, pendenza trattata come senza documento", linea);
			return null;
		}
	}

	private static byte[] byteArray(Object valore) {
		if (valore instanceof Blob blob) {
			try (InputStream flusso = blob.getBinaryStream()) {
				return flusso.readAllBytes();
			} catch (SQLException | IOException e) {
				throw new IllegalStateException("Lettura della richiesta di un'operazione fallita", e);
			}
		}
		return (byte[]) valore;
	}

	private static String testo(Object valore) {
		if (valore instanceof Clob clob) {
			try (Reader lettore = clob.getCharacterStream()) {
				java.io.StringWriter testo = new java.io.StringWriter();
				lettore.transferTo(testo);
				return testo.toString();
			} catch (SQLException | IOException e) {
				throw new IllegalStateException("Lettura di un campo di testo della pendenza fallita", e);
			}
		}
		return valore == null ? null : valore.toString();
	}
}
