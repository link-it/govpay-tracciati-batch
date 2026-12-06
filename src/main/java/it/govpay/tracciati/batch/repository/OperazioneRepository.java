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

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import it.govpay.tracciati.batch.entity.Operazione;
import it.govpay.tracciati.batch.entity.StatoOperazione;
import it.govpay.tracciati.batch.entity.TipoOperazione;

/**
 * Repository delle operazioni (esiti per linea) di un tracciato.
 */
public interface OperazioneRepository extends JpaRepository<Operazione, Long> {

	/**
	 * Operazione già registrata per una linea del tracciato. Usata per l'upsert idempotente
	 * in ripartenza (una linea elaborata due volte deve aggiornare, non duplicare).
	 */
	Optional<Operazione> findByIdTracciatoAndLineaElaborazione(Long idTracciato, Long lineaElaborazione);

	/** Linee del tracciato che hanno gia' un esito. */
	@Query("SELECT o.lineaElaborazione FROM Operazione o WHERE o.idTracciato = :idTracciato")
	Set<Long> findLineeElaborate(@Param("idTracciato") Long idTracciato);

	/** Linea, stato e dettaglio dell'esito delle operazioni del tracciato, senza i dati di richiesta e risposta. */
	@Query("SELECT o.lineaElaborazione, o.stato, o.dettaglioEsito FROM Operazione o WHERE o.idTracciato = :idTracciato")
	List<Object[]> findEsitiLinee(@Param("idTracciato") Long idTracciato);

	/** Numero di operazioni del tracciato per tipo ed esito. */
	long countByIdTracciatoAndTipoOperazioneAndStato(Long idTracciato, TipoOperazione tipoOperazione,
			StatoOperazione stato);

	/** Ultima operazione, in ordine di linea, con l'esito indicato. */
	Optional<Operazione> findFirstByIdTracciatoAndStatoOrderByLineaElaborazioneDesc(Long idTracciato,
			StatoOperazione stato);


	/** Operazioni del tracciato in ordine di linea, per la produzione dell'esito (paginata). */
	List<Operazione> findByIdTracciatoOrderByLineaElaborazioneAsc(Long idTracciato, Pageable pageable);
}
