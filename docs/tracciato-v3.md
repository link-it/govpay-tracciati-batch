# Tracciato v3 — formato del file

> Stato: **BOZZA** · Progetto: `govpay-tracciati-batch`
>
> Il tracciato v3 carica posizioni debitorie con operazioni tipizzate sulle API v3 di `govpay-pendenze-api`. È solo JSON. Il tracciato v2 (JSON e CSV) resta com'è.

---

## 1. Struttura del file

```json
{
  "versione": 3,
  "idDominio": "12345678901",
  "operazioni": [
    {
      "id": "op-1",
      "tipo": "ADD_POSIZIONE",
      "idA2A": "GESTIONALE",
      "richiesta": { "codDocumento": "TARI-2026", "descrizione": "Tassa rifiuti 2026", "debitori": [ ... ] },
      "personalizzazioneAvviso": { "linguaSecondaria": "en", "causaleTradotta": "Waste tax 2026" }
    },
    {
      "id": "op-2",
      "tipo": "ANNULLA_OPZIONE",
      "idA2A": "GESTIONALE",
      "codDocumento": "TARI-2026",
      "debitore": "RSSMRA80A01H501U",
      "tipologia": "PIANO_RATEALE"
    }
  ]
}
```

| Campo | Contenuto |
|---|---|
| `versione` | `3`. Se manca il file è v2 |
| `idDominio` | Dominio del tracciato, uno solo per file. Deve coincidere con quello del tracciato |
| `operazioni` | Elenco eseguito nell'ordine del file |

| Contenuto | Trattamento |
|---|---|
| `versione` assente | v2 |
| `versione: 3` | v3 |
| altro valore | rifiutato |
| `operazioni` senza `versione`, oppure `inserimenti`/`annullamenti` con `versione: 3` | rifiutato |

Ogni operazione ha:
- `id`: identificativo univoco nel file, riportato nell'esito;
- `tipo`: uno dei tipi della tabella seguente;
- `idA2A`: l'applicazione per conto della quale si scrive;
- i campi di riferimento del tipo;
- `richiesta` o `patch`, dove previsti: lo stesso corpo dell'API.

L'operazione è esplicita (nessun «crea o aggiorna») ed è eseguita o scartata per intero.

## 2. Operazioni

| Tipo | Riferimenti | Corpo | Chiamata v3 |
|---|---|---|---|
| `ADD_POSIZIONE` | — | `richiesta`: `NuovaPosizioneDebitoria` senza `idDominio` | `POST /posizioni-debitorie/{idA2A}` |
| `PATCH_POSIZIONE` | `codDocumento` | `patch`: `/descrizione`, `/dataPubblicazione` | `PATCH .../{idPosizioneDebitoria}` |
| `ADD_DEBITORE` | `codDocumento` | `richiesta`: `NuovoDebitorePosizione` | `POST .../debitori` |
| `PATCH_DEBITORE` | `codDocumento`, `debitore` | `patch`: campi di `/soggetto/...` | `PATCH .../debitori/{identificativo}` |
| `DEL_DEBITORE` | `codDocumento`, `debitore` | — | `DELETE .../debitori/{identificativo}` |
| `ADD_OPZIONE` | `codDocumento` | `richiesta`: elenco di `NuovaOpzionePagamentoDebitore`, una per ogni debitore della posizione | `POST .../opzioni-pagamento` |
| `ANNULLA_OPZIONE` | `codDocumento`, opzione | — | `PATCH .../opzioni-pagamento/{id}`, `/stato` = `ANNULLATA` |
| `RIPR_OPZIONE` | `codDocumento`, opzione | — | `PATCH .../opzioni-pagamento/{id}`, `/stato` = `DISPONIBILE` |
| `SEND_OPZIONE` | `codDocumento`, opzione | `patch`: `/sendAbilitato`, `/sendNav` | `PATCH .../opzioni-pagamento/{id}` |
| `ADD_PENDENZA` | `codDocumento`, opzione | `richiesta`: `NuovaPendenza` | `POST .../opzioni-pagamento/{id}/pendenze` |
| `PUT_PENDENZA` | `idPendenza` | `richiesta`: `NuovaPendenza` | `PUT /pendenze/{idA2A}/{idPendenza}` |
| `ANNULLA_PEND` | `idPendenza` | — | `PATCH /pendenze/{idA2A}/{idPendenza}`, `/stato` |
| `RIPR_PEND` | `idPendenza` | — | `PATCH /pendenze/{idA2A}/{idPendenza}`, `/stato` |

## 3. Riferimenti

| Oggetto | Come si indica |
|---|---|
| Posizione | `codDocumento`. Il batch compone l'IUPD con `idA2A` e `idDominio` |
| Debitore | `debitore`: l'`identificativo`, dentro la posizione |
| Pendenza | `idPendenza` |
| Opzione | `debitore` e `tipologia`, oppure `idOpzionePagamento` se noto |

- Nella risoluzione di debitore e tipologia le opzioni `ANNULLATA` sono ignorate. Se il riferimento è ambiguo l'operazione è rifiutata, con errore esplicito.
- `RIPR_OPZIONE` indica sempre l'`idOpzionePagamento`.
- `ANNULLA_PEND` e `RIPR_PEND` hanno la regola del wrapper v2: agiscono solo se la pendenza è l'unica della sua opzione, e in quel caso annullano o ripristinano l'opzione. Altrimenti pendenze-api risponde 409, riportato come esito negativo.
- `ADD_OPZIONE` porta l'elenco del contratto v3, con `identificativoDebitore` e `opzionePagamento` per ciascun debitore della posizione e nessun altro. Il campo `debitore` non è ammesso. Le regole sull'elenco sono quelle di pendenze-api, che rifiuta anche l'aggiunta se la posizione ha già un'opzione `ATTIVATA`.
- Annullare una singola rata di un piano non è previsto: si annulla il piano e se ne aggiunge uno nuovo.

## 4. Dipendenze ed esecuzione

- Non c'è un campo `dipendeDa`. La dipendenza si ricava dal riferimento a ciò che un'operazione precedente crea.
- Se l'operazione da cui si dipende è fallita o ha esito incerto, la dipendente non è eseguita, con una motivazione distinta dall'errore della chiamata.
- Sequenza in ordine: tutte le operazioni della stessa posizione, più quelle che condividono `(idA2A, idPendenza)`. Una pendenza indicata per `idPendenza` che il file non ha creato è letta una volta da pendenze-api, e le sue operazioni entrano nella sequenza della sua posizione. Se la lettura non riesce l'operazione resta in una sequenza propria e riporta l'errore della sua chiamata. Sequenze diverse sono indipendenti e vanno in parallelo, a lotti come per la v2 (`caricamento-chunk-size`, `caricamento-pool-size`).
- Una sola fase, nell'ordine del file.
- Ogni chiamata è eseguita una sola volta, senza nuovi tentativi, con gli stessi casi di esito della v2 (400, 403, 404, 409 e 422 negativi con il motivo di pendenze-api; 5xx o timeout «Esito incerto»; API non raggiungibile).

## 5. Lingua secondaria

`personalizzazioneAvviso` ha lo schema del contratto v3 (`linguaSecondaria`, `causaleTradotta`, `informativaImporto`, `informativaImportoTradotta`). Si indica sull'operazione della posizione (`ADD_POSIZIONE`, `PATCH_POSIZIONE`) e vale per tutti i suoi debitori. La v3 non conserva la lingua: senza il blocco l'avviso esce in italiano.

## 6. Stampa degli avvisi

- Una volta, a fine tracciato, sullo stato finale: una stampa per ogni posizione e debitore toccati da almeno un'operazione riuscita. Se si modifica la posizione, si ristampano tutti i suoi debitori.
- I debitori della posizione e la posizione e il debitore di una pendenza indicata per `idPendenza` sono letti da pendenze-api. Un debitore rimosso non è stampato.
- Se la posizione ha operazioni fallite si stampa lo stato esistente.
- Nulla da stampare, combinazione di opzioni non rappresentabile, `dataPubblicazione` futura o lettura non riuscita: la stampa conta come negativa. Come nella v2, l'esito delle stampe è solo nei contatori `numStampeOk`/`numStampeKo` e nel log; il file di esito non lo riporta.

## 7. Esito

```json
{
  "idTracciato": "tracciato-2026-12.json",
  "versione": 3,
  "operazioni": [
    { "id": "op-1", "tipo": "ADD_POSIZIONE", "idA2A": "GESTIONALE", "numero": 1, "stato": "ESEGUITO",
      "esito": "ADD_POSIZIONE_OK", "dati": { ... } }
  ]
}
```

`idTracciato` è il nome del file caricato, come nella v2. Un elemento per operazione, nell'ordine del file. `stato` è `ESEGUITO` o `SCARTATO`; `esito` è `<tipo>_OK`, `<tipo>_KO` o il codice indicato da pendenze-api; `descrizioneEsito` riporta il motivo di un esito negativo; `dati` è la risposta di pendenze-api, con gli identificativi e i numeri avviso prodotti, oppure il motivo del rifiuto.

## 8. Operazioni scartate

Sono scartate, senza chiamare pendenze-api:
- `tipo` sconosciuto;
- `id` mancante, o già usato da un'operazione precedente (la prima occorrenza resta valida);
- campo di riferimento mancante o non valido per il tipo;
- `richiesta` o `patch` mancanti, o non oggetto;
- `idDominio` della richiesta diverso da quello del file;
- opzione ambigua o non trovata;
- operazione che dipende da una fallita o con esito incerto (motivazione distinta).

Le operazioni scartate non interrompono le altre.

## 9. Da confermare

- `idA2A` per operazione: serve perché il batch scrive per conto di più applicazioni.
- Se `personalizzazioneAvviso` è presente su più operazioni della stessa posizione: vale l'ultima del file la cui chiamata è riuscita.
