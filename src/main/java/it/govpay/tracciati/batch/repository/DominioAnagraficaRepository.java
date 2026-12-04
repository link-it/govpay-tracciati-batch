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

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import it.govpay.common.entity.DominioEntity;

/** Repository dei domini. */
public interface DominioAnagraficaRepository extends JpaRepository<DominioEntity, Long> {

	@Query("SELECT e.id FROM DominioEntity e WHERE e.codDominio = :codDominio")
	Optional<Long> findId(@Param("codDominio") String codDominio);

	/** Codice del dominio titolare di un iban di accredito. */
	@Query(value = "SELECT d.cod_dominio FROM iban_accredito i JOIN domini d ON d.id = i.id_dominio "
			+ "WHERE i.cod_iban = :iban", nativeQuery = true)
	Optional<String> findCodDominioByIban(@Param("iban") String iban);
}
