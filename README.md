# Estensioni del cliente per OMS Flow

Questo è il **tuo** repository: custom method, servizi REST, oggetti e campi custom, impostazioni e flow che
aggiungi al prodotto. È separato dal codice di OMS Flow: dipende solo dall'SDK (`com.omsflow:oms-sdk`, scope
`provided`) e si installa sul tenant con il **deploy**, come le classi Apex su Salesforce.

Il progetto nasce con degli **esempi funzionanti**: prendili come riferimento, modificali o cancellali. Gli
aggiornamenti del prodotto non toccano questo repository: ricevi solo le nuove versioni di SDK e plugin
(proprietà `oms-sdk.version` e `oms-maven-plugin.version` del `pom.xml`).

## Cosa c'è dentro

```
src/main/java/com/cliente/oms/
  FraudActions.java        custom method FraudScore e HoldForFraudReview (impostazione e campo custom, uso da un flow)
  LoyaltyActions.java      custom method minimo AddLoyaltyPoints
  SapIntegrationApi.java   servizio REST "Integrazione SAP": POST /sap/fulfillment-status, GET /sap/orders/{orderNumber}
src/main/oms/
  objects/SapMessage__c.json                 oggetto custom (tabella vera sap_message__c)
  fields/SapMessage__c.*.json                i suoi campi
  fields/OrderSummary.fraudScore.json        campo custom su un oggetto standard (anche loyaltyPoints, FulfillmentOrder.sapDocument)
  settings/custom.fraud.threshold.json       impostazione del cliente, letta con SettingsApi
  flows/fraud-check.json                     flow sul punto di estensione beforeRouting (usa FraudScore)
  flows/loyalty-points.json                  flow su afterOrderSummaryCreated (Get Records, Assignment, Decision, AddLoyaltyPoints)
src/schema/java/           classi dello Schema generate da oms:schema (una per oggetto: getter, setter, Field; mai deployate)
oms.properties             url e tenant del deploy (il token NON sta qui)
.run/                      configurazioni IntelliJ "OMS login/deploy/validate/schema/retrieve/status"
mvnw.cmd                   Maven senza installarlo (basta Java 17)
```

## Primo avvio

Il repository è stato creato da `oms init` con il primo commit: per pubblicarlo sul tuo Git
`git remote add origin <url>` e `git push -u origin HEAD`. Apri la cartella in IntelliJ (File > Open > `pom.xml` > Open as Project), poi dal terminale:

```powershell
.\mvnw.cmd oms:login "-Doms.url=http://localhost:8080" "-Doms.tenant=default"
```

Una volta sola: chiede utente e password e salva un token personale da 90 giorni in
`%USERPROFILE%\.oms\credentials.json` (mai nel progetto). Poi:

```powershell
.\mvnw.cmd oms:validate
```

```powershell
.\mvnw.cmd oms:deploy
```

`validate` compila e controlla sul server senza cambiare nulla, `deploy` invia codice e metadati (tutto o niente).
Gli esempi sono subito attivi: i box **CUSTOM METHOD** nel designer, il servizio in **Servizi**, i flow in
**Estensioni**, il codice in **Codice**.

Altri comandi (anche dal pannello Maven > Plugins > oms o dalle configurazioni "OMS ..." di IntelliJ):

| Comando | Cosa fa |
|---|---|
| `mvnw.cmd oms:schema` | scrive in `src/schema/java/com/omsflow/schema` una classe per oggetto del tenant (campi standard e personalizzati), più oggetti e campi locali non ancora deployati |
| `mvnw.cmd oms:status` | file nuovi, modificati o cancellati in locale e cambiati sul server dall'ultimo sync |
| `mvnw.cmd oms:retrieve` | scarica ciò che hanno deployato i colleghi; se un file è cambiato da entrambe le parti la versione del server va in `<file>.server` |
| `mvnw.cmd oms:deploy -Doms.force` | sovrascrive le modifiche fatte da altri sul server |
| `mvnw.cmd oms:deploy -Doms.alias=test` | deploy su un altro ambiente (login con `-Doms.alias=test`) |

In CI: variabili `OMS_URL`, `OMS_TENANT` e `OMS_TOKEN` (token personale creato dalla pagina Codice).

## Aggiungere le tue estensioni

**Custom method** (box del designer). Una classe `@OmsExtension("Categoria")` con metodi `@InvocableAction`:
input e output sono record, le API della piattaforma arrivano dal costruttore.

```java
@OmsExtension("Magazzino")
public class StockActions {
    private final Database db;
    public StockActions(Database db) { this.db = db; }

    public record Input(@ActionParam(label = "SKU", required = true) String sku) {}
    public record Output(int available) {}

    @InvocableAction(name = "CheckStock", label = "Verifica giacenza", category = "Magazzino")
    public Output check(Input in, ActionContext ctx) { ... }
}
```

**Servizio REST** (`/api/ext/...`, chiamato con l'header `X-Api-Key`). Una classe `@OmsExtension("Nome servizio")`
con metodi `@RestEndpoint(method, path)`: parametri un record per il corpo JSON e/o `RestRequest`, ritorno un
oggetto (JSON 200), `RestResponse` o `RestException` (400, 404, 422...). Ogni chiamata è una transazione. Il
servizio compare in **Servizi** con console di test, log (`Log` dell'SDK) e collection Postman.

**Oggetto custom**: `src/main/oms/objects/<Nome__c>.json` (`name`, `label`, `pluralLabel`, `description`).
**Campo custom**: `src/main/oms/fields/<Oggetto>.<campo>.json` (`objectType`, `name`, `label`, `type` tra
`string`, `number`, `boolean`, `date`, `select`, `json`; `options`, `defaultValue`, `required`, `indexed`, `unique`).
Oggetti e campi creati nello stesso deploy sono già utilizzabili dal codice. Nel codice e nei flow i campi custom
si chiamano `customFields.<campo>`.

**Impostazione**: `src/main/oms/settings/<chiave>.json` con `definition` (chiave `custom.*`) e, se serve, `value`.
**Flow**: `src/main/oms/flows/<flowKey>.json`. Il modo più comodo è disegnarlo nel designer della piattaforma e poi
portarlo qui con `oms:retrieve`.

**Dati**: si leggono e scrivono con `Database` e le classi dello Schema (`src/schema/java`, generate da `oms:schema`,
una per oggetto con getter, setter dei soli campi modificabili e costanti `Field` per le query), come entità JPA:

```java
FulfillmentOrder fo = db.one(FulfillmentOrder.foNumber.eq(n));          // 404 se non esiste
fo.setStatus(FulfillmentOrder.Status.SHIPPED).setTrackingNumber(t);    // lo stato passa dalle regole del prodotto
fo.setSapDocument(doc);                                                 // campo personalizzato
db.update(fo);                                                          // scrive i soli campi cambiati
List<Case> aperti = db.list(Case.orderId.eq(fo.getOrderId()).and(Case.status.eq(Case.Status.NEW)));
db.insert(new SapMessage__c().setOrderId(fo.getOrderId()).setName("..."));
```

Un oggetto o un campo inesistente è un errore di compilazione, in IntelliJ e al deploy.

## Regole

- Solo JDK + SDK: niente librerie esterne, file system, thread, riflessione, socket, `System.exit` (come Apex).
  Il server compila tutti i sorgenti del tenant e controlla il bytecode.
- Pacchetti del cliente (es. `com.cliente...`): `com.omsflow` è riservato alla piattaforma.
- Gli stati del dominio (ordini, fulfillment order) si cambiano con `setStatus` + `db.update`: le classi dello
  Schema hanno il setter solo per i campi che puoi scrivere, le regole del prodotto si applicano da sole.
- Il deploy vale solo per il tenant di destinazione. Oggetti e campi non si cancellano con il deploy (si fa da
  Object Settings).
- Errori del server nel formato `src/main/java/...:riga: errore: ...`, cliccabili nella console di IntelliJ.

## Alternativa: il jar

`build.cmd` (o `mvnw.cmd package`) crea `target\<progetto>-1.0.0.jar` da caricare in **Estensioni > Carica jar**:
vale per tutti i tenant, ma non porta i metadati e chi carica per ultimo sovrascrive gli altri. Con più
sviluppatori usa il deploy.
