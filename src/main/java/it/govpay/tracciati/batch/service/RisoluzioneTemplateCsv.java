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

import java.text.MessageFormat;
import java.util.function.Function;

import org.springframework.stereotype.Component;

import it.govpay.common.configurazione.service.ConfigurazioneService;
import it.govpay.tracciati.batch.dto.TemplateCsv;
import it.govpay.tracciati.batch.entity.TipoVersamento;
import it.govpay.tracciati.batch.entity.TipoVersamentoDominio;
import it.govpay.tracciati.batch.entity.Tracciato;
import it.govpay.tracciati.batch.repository.DominioAnagraficaRepository;
import it.govpay.tracciati.batch.repository.TipoVersamentoDominioRepository;
import it.govpay.tracciati.batch.repository.TipoVersamentoRepository;

/**
 * Template di un tracciato CSV: se il tracciato indica il tipo pendenza, quelli del tipo per il
 * dominio (ogni campo mancante vale quello del tipo), purche' ci siano tutti; altrimenti quelli
 * della configurazione {@code tracciato_csv}.
 */
@Component
public class RisoluzioneTemplateCsv {

	private final DominioAnagraficaRepository dominioRepository;
	private final TipoVersamentoRepository tipoRepository;
	private final TipoVersamentoDominioRepository tipoDominioRepository;
	private final ConfigurazioneService configurazioneService;

	public RisoluzioneTemplateCsv(DominioAnagraficaRepository dominioRepository,
			TipoVersamentoRepository tipoRepository, TipoVersamentoDominioRepository tipoDominioRepository,
			ConfigurazioneService configurazioneService) {
		this.dominioRepository = dominioRepository;
		this.tipoRepository = tipoRepository;
		this.tipoDominioRepository = tipoDominioRepository;
		this.configurazioneService = configurazioneService;
	}

	public TemplateCsv risolvi(Tracciato tracciato) {
		Long idDominio = this.dominioRepository.findId(tracciato.getCodDominio())
				.orElseThrow(() -> new IllegalStateException(
						MessageFormat.format("Dominio [{0}] inesistente.", tracciato.getCodDominio())));
		if (tracciato.getCodTipoVersamento() != null) {
			TemplateCsv delTipo = delTipo(tracciato, idDominio);
			if (delTipo.completo()) {
				return delTipo;
			}
		}
		TemplateCsv configurato = this.configurazioneService.getTracciatoCsv()
				.map(c -> new TemplateCsv(c.getTipo(), c.getIntestazione(), c.getRichiesta(), c.getRisposta()))
				.orElse(null);
		if (configurato == null || !configurato.completo()) {
			throw new IllegalStateException("Template dei tracciati CSV non configurato");
		}
		return configurato;
	}

	private TemplateCsv delTipo(Tracciato tracciato, Long idDominio) {
		String inesistente = MessageFormat.format("Tipo Versamento [{0}] inesistente per il Dominio: [{1}].",
				tracciato.getCodTipoVersamento(), tracciato.getCodDominio());
		TipoVersamento tipo = this.tipoRepository.findByCodTipoVersamento(tracciato.getCodTipoVersamento())
				.orElseThrow(() -> new IllegalStateException(inesistente));
		TipoVersamentoDominio dominio = this.tipoDominioRepository
				.findByIdDominioAndIdTipoVersamento(idDominio, tipo.getId())
				.orElseThrow(() -> new IllegalStateException(inesistente));
		return new TemplateCsv(
				primo(dominio, tipo, TipoVersamentoDominio::getTracCsvTipo, TipoVersamento::getTracCsvTipo),
				primo(dominio, tipo, TipoVersamentoDominio::getTracCsvHeaderRisposta,
						TipoVersamento::getTracCsvHeaderRisposta),
				primo(dominio, tipo, TipoVersamentoDominio::getTracCsvTemplateRichiesta,
						TipoVersamento::getTracCsvTemplateRichiesta),
				primo(dominio, tipo, TipoVersamentoDominio::getTracCsvTemplateRisposta,
						TipoVersamento::getTracCsvTemplateRisposta));
	}

	private static String primo(TipoVersamentoDominio dominio, TipoVersamento tipo,
			Function<TipoVersamentoDominio, String> delDominio, Function<TipoVersamento, String> delTipo) {
		String valore = delDominio.apply(dominio);
		return valore != null ? valore : delTipo.apply(tipo);
	}
}
