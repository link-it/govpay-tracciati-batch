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
package it.govpay.tracciati.batch.service;

import java.math.BigDecimal;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import it.govpay.tracciati.batch.repository.TipoVersamentoRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Valorizza i campi che la riga di un tracciato puo' omettere e che le API v2 richiedono.
 *
 * <ul>
 * <li>{@code idTipoPendenza} assente, dalla prima voce: {@code BOLLOT} per un bollo telematico,
 * altrimenti {@code codEntrata}, altrimenti il tipo delle pendenze libere. Se il tipo cosi'
 * ricavato non e' censito si usa quello delle pendenze non censite.</li>
 * <li>{@code importo} assente: la somma degli importi delle voci, se ogni voce ne ha uno.</li>
 * <li>{@code soggettoPagatore}: {@code identificativo} e {@code anagrafica} mancanti valgono
 * {@value #ANONIMO}; {@code tipo} mancante vale {@code G} per un identificativo di 11 cifre,
 * altrimenti {@code F}.</li>
 * </ul>
 */
@Component
public class CompletamentoPendenza {

	private static final String ANONIMO = "ANONIMO";
	private static final String TIPO_BOLLO = "BOLLOT";
	private static final Pattern PARTITA_IVA = Pattern.compile("[0-9]{11}");

	private final TipoVersamentoRepository tipoVersamentoRepository;
	private final String tipoLibero;
	private final String tipoNonCensito;

	public CompletamentoPendenza(TipoVersamentoRepository tipoVersamentoRepository,
			@Value("${govpay.tracciati.tipo-pendenza.libera:LIBERO}") String tipoLibero,
			@Value("${govpay.tracciati.tipo-pendenza.non-censita:LIBERO}") String tipoNonCensito) {
		this.tipoVersamentoRepository = tipoVersamentoRepository;
		this.tipoLibero = tipoLibero;
		this.tipoNonCensito = tipoNonCensito;
	}

	public void completa(ObjectNode pendenza) {
		completaTipoPendenza(pendenza);
		completaImporto(pendenza);
		completaSoggettoPagatore(pendenza);
	}

	private void completaTipoPendenza(ObjectNode pendenza) {
		JsonNode primaVoce = pendenza.path("voci").path(0);
		if (presente(pendenza, "idTipoPendenza") || !primaVoce.isObject()) {
			return;
		}
		String tipo = tipoDellaVoce(primaVoce);
		if (this.tipoVersamentoRepository.findByCodTipoVersamento(tipo).isEmpty()) {
			tipo = this.tipoNonCensito;
		}
		pendenza.put("idTipoPendenza", tipo);
	}

	private void completaImporto(ObjectNode pendenza) {
		JsonNode voci = pendenza.path("voci");
		if (presente(pendenza, "importo") || !voci.isArray() || voci.isEmpty()) {
			return;
		}
		BigDecimal somma = BigDecimal.ZERO;
		for (JsonNode voce : voci) {
			BigDecimal importo = numero(voce.path("importo"));
			if (importo == null) {
				return;
			}
			somma = somma.add(importo);
		}
		pendenza.put("importo", somma);
	}

	/** Valore di un importo, numerico o testuale; null se non e' un numero. */
	private static BigDecimal numero(JsonNode valore) {
		if (valore.isNumber()) {
			return valore.decimalValue();
		}
		if (!valore.isString()) {
			return null;
		}
		try {
			return new BigDecimal(valore.asString());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private String tipoDellaVoce(JsonNode voce) {
		if (presente(voce, "hashDocumento") && presente(voce, "tipoBollo") && presente(voce, "provinciaResidenza")) {
			return TIPO_BOLLO;
		}
		return presente(voce, "codEntrata") ? voce.path("codEntrata").asString() : this.tipoLibero;
	}

	private void completaSoggettoPagatore(ObjectNode pendenza) {
		if (!presente(pendenza, "soggettoPagatore")) {
			pendenza.putObject("soggettoPagatore");
		}
		if (pendenza.get("soggettoPagatore") instanceof ObjectNode soggetto) {
			anonimoSeVuoto(soggetto, "identificativo");
			anonimoSeVuoto(soggetto, "anagrafica");
			if (!presente(soggetto, "tipo")) {
				boolean partitaIva = PARTITA_IVA.matcher(soggetto.path("identificativo").asString("")).matches();
				soggetto.put("tipo", partitaIva ? "G" : "F");
			}
		}
	}

	private static void anonimoSeVuoto(ObjectNode soggetto, String campo) {
		JsonNode valore = soggetto.path(campo);
		if (!presente(soggetto, campo) || (valore.isString() && valore.asString().isBlank())) {
			soggetto.put(campo, ANONIMO);
		}
	}

	private static boolean presente(JsonNode nodo, String campo) {
		JsonNode valore = nodo.path(campo);
		return !valore.isMissingNode() && !valore.isNull();
	}
}
