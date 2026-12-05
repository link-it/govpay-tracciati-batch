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
package it.govpay.tracciati.batch.csv;

/** Oggetti a disposizione del template di risposta, con i nomi dei metodi usati dai template. */
public final class ModelloEsito {

	private ModelloEsito() {
	}

	public static class Applicazione {
		private final String codApplicazione;

		public Applicazione(String codApplicazione) {
			this.codApplicazione = codApplicazione;
		}

		public String getCodApplicazione() {
			return this.codApplicazione;
		}
	}

	public static class Dominio {
		private final String codDominio;

		public Dominio(String codDominio) {
			this.codDominio = codDominio;
		}

		public String getCodDominio() {
			return this.codDominio;
		}
	}

	public static class Documento {
		private final String codDocumento;

		public Documento(String codDocumento) {
			this.codDocumento = codDocumento;
		}

		public String getCodDocumento() {
			return this.codDocumento;
		}
	}

	public static class Versamento {
		private final String codVersamentoEnte;
		private final String numeroAvviso;
		private final Long idDocumento;
		private final Anagrafica anagraficaDebitore;

		public Versamento(String codVersamentoEnte, String numeroAvviso, Long idDocumento,
				Anagrafica anagraficaDebitore) {
			this.codVersamentoEnte = codVersamentoEnte;
			this.numeroAvviso = numeroAvviso;
			this.idDocumento = idDocumento;
			this.anagraficaDebitore = anagraficaDebitore;
		}

		public String getCodVersamentoEnte() {
			return this.codVersamentoEnte;
		}

		public String getNumeroAvviso() {
			return this.numeroAvviso;
		}

		public Long getIdDocumento() {
			return this.idDocumento;
		}

		public Anagrafica getAnagraficaDebitore() {
			return this.anagraficaDebitore;
		}
	}

	/** Tipo del debitore: persona fisica o giuridica. */
	public enum TipoDebitore {
		F, G
	}

	public static class Anagrafica {
		private final String[] valori;

		/**
		 * @param valori tipo, identificativo, anagrafica, indirizzo, civico, cap, localita,
		 *               provincia, nazione, email, cellulare
		 */
		public Anagrafica(String... valori) {
			this.valori = valori.clone();
		}

		public TipoDebitore getTipo() {
			return this.valori[0] == null ? null : TipoDebitore.valueOf(this.valori[0].trim());
		}

		public String getCodUnivoco() {
			return this.valori[1];
		}

		public String getRagioneSociale() {
			return this.valori[2];
		}

		public String getIndirizzo() {
			return this.valori[3];
		}

		public String getCivico() {
			return this.valori[4];
		}

		public String getCap() {
			return this.valori[5];
		}

		public String getLocalita() {
			return this.valori[6];
		}

		public String getProvincia() {
			return this.valori[7];
		}

		public String getNazione() {
			return this.valori[8];
		}

		public String getEmail() {
			return this.valori[9];
		}

		public String getCellulare() {
			return this.valori[10];
		}
	}
}
