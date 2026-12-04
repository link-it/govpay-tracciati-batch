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
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import it.govpay.tracciati.batch.dto.RisultatoStampa;

/**
 * Costruisce lo ZIP degli avvisi PDF di un tracciato. I nomi dei risultati devono essere
 * distinti. Stateful: un'istanza per tracciato.
 *
 * <p>Scrive direttamente sullo stream di destinazione (tipicamente quello verso la colonna
 * {@code tracciati.zip_stampe}, vedi {@link ZipStampeStore}) senza accumulare l'archivio in memoria.
 * {@link #chiudi()} completa l'archivio ma <b>non chiude</b> lo stream sottostante, che resta in
 * carico al chiamante.</p>
 */
public class ZipStampeBuilder {

	private static final String MESSAGGIO_NESSUN_AVVISO = "Attenzione: non sono presenti inserimenti andati a buon fine nel tracciato selezionato.";

	private final ZipOutputStream zos;
	private int numeroPdf;

	public ZipStampeBuilder(OutputStream destinazione) {
		this.zos = new ZipOutputStream(destinazione);
	}

	/** Aggiunge il PDF dell'avviso allo ZIP, saltando gli esiti KO. */
	public void aggiungi(RisultatoStampa risultato) throws IOException {
		if (!risultato.ok() || risultato.pdf() == null) {
			return;
		}
		this.zos.putNextEntry(new ZipEntry(risultato.nomeFile() + ".pdf"));
		this.zos.write(risultato.pdf());
		this.zos.closeEntry();
		this.numeroPdf++;
	}

	/** Numero di PDF inseriti. */
	public int getNumeroPdf() {
		return this.numeroPdf;
	}

	/**
	 * Completa lo ZIP; se non contiene alcun avviso inserisce un {@code errore.txt} (come il legacy).
	 * Lo stream di destinazione non viene chiuso.
	 */
	public void chiudi() throws IOException {
		if (this.numeroPdf == 0) {
			this.zos.putNextEntry(new ZipEntry("errore.txt"));
			this.zos.write(MESSAGGIO_NESSUN_AVVISO.getBytes(StandardCharsets.UTF_8));
			this.zos.closeEntry();
		}
		this.zos.finish();
		this.zos.flush();
	}
}
