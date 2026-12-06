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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

import org.springframework.core.task.AsyncTaskExecutor;

/**
 * Esegue in parallelo le sequenze di elementi: le sequenze sono accorpate in lotti di almeno
 * {@code dimensione} elementi senza spezzarne nessuna, e ogni lotto e' eseguito da un thread, un
 * elemento dopo l'altro. Attende la fine di tutti i lotti anche se uno fallisce.
 */
final class LottiParalleli {

	private LottiParalleli() {
	}

	static <T> void esegui(List<List<T>> sequenze, int dimensione, Consumer<List<T>> lotto,
			AsyncTaskExecutor executor) {
		List<CompletableFuture<Void>> futures = new ArrayList<>();
		List<T> corrente = new ArrayList<>();
		for (int i = 0; i < sequenze.size(); i++) {
			corrente.addAll(sequenze.get(i));
			if (corrente.size() >= dimensione || i == sequenze.size() - 1) {
				List<T> elementi = corrente;
				futures.add(CompletableFuture.runAsync(() -> lotto.accept(elementi), executor));
				corrente = new ArrayList<>();
			}
		}
		try {
			CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
		} catch (CompletionException e) {
			if (e.getCause() instanceof RuntimeException causa) {
				throw causa;
			}
			throw e;
		}
	}
}
