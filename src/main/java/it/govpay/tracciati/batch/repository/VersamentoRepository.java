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
package it.govpay.tracciati.batch.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import it.govpay.tracciati.batch.entity.Versamento;

/**
 * Repository delle posizioni debitorie (versamenti).
 */
public interface VersamentoRepository extends JpaRepository<Versamento, Long> {

	/** Posizione già presente per (applicazione, cod versamento ente): vincolo di unicità su DB. */
	Optional<Versamento> findByIdApplicazioneAndCodVersamentoEnte(Long idApplicazione, String codVersamentoEnte);

	/** Riferimenti della pendenza di un'applicazione, senza caricare l'intera riga. */
	@Query("SELECT new it.govpay.tracciati.batch.repository.RiferimentoVersamento("
			+ "v.id, v.idDominio, v.iuvVersamento) FROM Versamento v "
			+ "WHERE v.idApplicazione = :idApplicazione AND v.codVersamentoEnte = :codVersamentoEnte")
	Optional<RiferimentoVersamento> findRiferimento(@Param("idApplicazione") Long idApplicazione,
			@Param("codVersamentoEnte") String codVersamentoEnte);

	/**
	 * Documento della posizione debitoria delle pendenze gia' presenti, come coppie
	 * (cod versamento ente, cod documento).
	 */
	@Query(value = "SELECT v.cod_versamento_ente, d.cod_documento FROM versamenti v "
			+ "JOIN opzioni_pagamento o ON o.id = v.id_opzione_pagamento "
			+ "JOIN pd_debitori p ON p.id = o.id_pd_debitore "
			+ "JOIN documenti d ON d.id = p.id_documento "
			+ "WHERE v.id_applicazione = :idApplicazione AND v.cod_versamento_ente IN (:codici)", nativeQuery = true)
	List<Object[]> findDocumenti(@Param("idApplicazione") Long idApplicazione,
			@Param("codici") Collection<String> codici);

	/**
	 * Dati di una pendenza per il file di esito: numero avviso, codice del tipo pendenza, id e
	 * codice del documento, poi tipo, identificativo, anagrafica, indirizzo, civico, cap,
	 * localita, provincia, nazione, email e cellulare del debitore.
	 */
	@Query(value = "SELECT v.numero_avviso, t.cod_tipo_versamento, d.id, d.cod_documento, b.tipo, "
			+ "b.identificativo, b.anagrafica, b.indirizzo, b.civico, b.cap, b.localita, b.provincia, "
			+ "b.nazione, b.email, b.cellulare FROM versamenti v "
			+ "LEFT JOIN tipi_versamento t ON t.id = v.id_tipo_versamento "
			+ "LEFT JOIN opzioni_pagamento o ON o.id = v.id_opzione_pagamento "
			+ "LEFT JOIN pd_debitori p ON p.id = o.id_pd_debitore "
			+ "LEFT JOIN debitori b ON b.id = p.id_debitore "
			+ "LEFT JOIN documenti d ON d.id = p.id_documento "
			+ "WHERE v.id_applicazione = :idApplicazione AND v.cod_versamento_ente = :codice", nativeQuery = true)
	List<Object[]> findDatiEsito(@Param("idApplicazione") Long idApplicazione, @Param("codice") String codice);

	/**
	 * Posizioni debitorie di un tracciato per cui produrre l'avviso: quelle con numero avviso,
	 * collegate al tracciato tramite le operazioni di inserimento ({@code operazioni.id_versamento}).
	 */
	@Query("SELECT v FROM Versamento v WHERE v.numeroAvviso IS NOT NULL AND v.id IN "
			+ "(SELECT o.idVersamento FROM Operazione o WHERE o.idTracciato = :idTracciato AND o.idVersamento IS NOT NULL "
			+ "AND o.tipoOperazione = it.govpay.tracciati.batch.entity.TipoOperazione.ADD)")
	List<Versamento> findVersamentiDaStampare(@Param("idTracciato") Long idTracciato, Pageable pageable);
}
