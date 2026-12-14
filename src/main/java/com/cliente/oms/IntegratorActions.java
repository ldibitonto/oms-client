package com.cliente.oms;

import com.omsflow.schema.OrderSummary;
import com.omsflow.sdk.ActionContext;
import com.omsflow.sdk.ActionParam;
import com.omsflow.sdk.InvocableAction;
import com.omsflow.sdk.OmsExtension;
import com.omsflow.sdk.api.ConnectorApi;
import com.omsflow.sdk.api.HttpApi;
import com.omsflow.sdk.api.OrderApi;
import com.omsflow.sdk.api.SettingsApi;
import com.omsflow.sdk.data.Database;
import com.omsflow.sdk.http.HttpRequest;

/**
 * ESEMPIO di chiamata a un sistema esterno dal codice: la creazione di una spedizione sul system integrator.
 * Ci sono due modi, qui uno accanto all'altro:
 * <ul>
 *   <li>{@link #createShipment}: tutto nel codice con {@link HttpApi} (come {@code Http} in Apex). Endpoint, token
 *       OAuth 2.0, payload e lettura della risposta sono scritti qui: serve quando la chiamata ha logica propria
 *       (più chiamate in sequenza, payload calcolato, risposte da interpretare);</li>
 *   <li>{@link #createShipmentWithConnector}: endpoint, credenziali e mappatura stanno nel menu Connettori della
 *       piattaforma e il codice chiama l'operazione con {@link ConnectorApi}. Se non serve altra logica, la stessa
 *       operazione si usa direttamente dal designer dei flow, senza codice.</li>
 * </ul>
 * Il sistema chiamato è il system integrator di prova incluso nel prodotto ({@code /mock/system-integrator}):
 * l'indirizzo e le credenziali del client sono impostazioni del cliente ({@code src/main/oms/settings}).
 */
@OmsExtension(value = "System integrator", description = "Spedizioni sul system integrator: chiamata scritta in codice e chiamata tramite connettore")
public class IntegratorActions {

    private final Database db;
    private final HttpApi http;
    private final ConnectorApi connectors;
    private final SettingsApi settings;
    private final OrderApi orders;

    public IntegratorActions(Database db, HttpApi http, ConnectorApi connectors, SettingsApi settings, OrderApi orders) {
        this.db = db;
        this.http = http;
        this.connectors = connectors;
        this.settings = settings;
        this.orders = orders;
    }

    public record ShipmentInput(@ActionParam(label = "Corriere", defaultValue = "BRT") String carrier) {}

    public record ShipmentResult(String shipmentId, String trackingNumber, String estimatedDelivery) {}

    // ---- il contratto del system integrator: i record hanno i nomi dei campi JSON

    public record Token(String access_token, long expires_in) {}

    public record ShipmentRequest(String orderNumber, String carrier, ShipTo shipTo, String source) {}

    public record ShipTo(String city, String country) {}

    public record ShipmentResponse(Shipment data, String message) {}

    public record Shipment(String shipmentId, String trackingNumber, String estimatedDelivery, String status) {}

    @InvocableAction(name = "CreateIntegratorShipment", label = "Crea spedizione (codice)", category = "System integrator",
            description = "Chiede un token OAuth 2.0 al system integrator e crea la spedizione dell'ordine. Tutta la chiamata è scritta in Java.")
    public ShipmentResult createShipment(ShipmentInput in, ActionContext ctx) {
        OrderSummary order = db.one(OrderSummary.orderId.eq(ctx.orderId()));
        String url = settings.get("custom.integrator.url", "http://localhost:8080/mock/system-integrator");

        // 1. il token: client credentials nell'header Basic, grant nel form
        Token token = http.send(HttpRequest.post(url + "/oauth/token")
                        .basicAuth(settings.get("custom.integrator.clientId", "oms-client"), settings.get("custom.integrator.clientSecret", "oms-secret"))
                        .form("grant_type", "client_credentials"))
                .requireOk()
                .as(Token.class);

        // 2. la spedizione: il record diventa il JSON della request, la response torna come record.
        //    requireOk: una risposta 4xx ferma il flow senza ritentare, 5xx e timeout vengono ritentati dal nodo
        ShipmentResponse response = http.send(HttpRequest.post(url + "/oauth2/shipments")
                        .bearer(token.access_token())
                        .body(new ShipmentRequest(order.getOrderNumber(), in.carrier(),
                                new ShipTo(order.getShippingCity(), order.getShippingCountry()), "OMS")))
                .requireOk()
                .as(ShipmentResponse.class);

        Shipment shipment = response.data();
        orders.log(ctx.orderId(), "INTEGRATOR_SHIPMENT", "Spedizione " + shipment.shipmentId() + " creata sul system integrator (tracking "
                + shipment.trackingNumber() + ")");
        return new ShipmentResult(shipment.shipmentId(), shipment.trackingNumber(), shipment.estimatedDelivery());
    }

    /** Input dell'operazione createShipment del connettore: i campi hanno i nomi dei suoi input. */
    public record ConnectorShipment(String orderNumber, String carrier, String city) {}

    @InvocableAction(name = "CreateShipmentWithConnector", label = "Crea spedizione (connettore)", category = "System integrator",
            description = "Stessa spedizione, ma indirizzo, OAuth 2.0 e mappatura sono quelli del connettore 'integrator' (menu Connettori, "
                    + "\"parti dal system integrator di prova\"). Il codice passa gli input e riceve gli output dell'operazione.")
    public ShipmentResult createShipmentWithConnector(ShipmentInput in, ActionContext ctx) {
        OrderSummary order = db.one(OrderSummary.orderId.eq(ctx.orderId()));
        ShipmentResult shipment = connectors.call("integrator", "createShipment",
                new ConnectorShipment(order.getOrderNumber(), in.carrier(), order.getShippingCity()), ShipmentResult.class);
        orders.log(ctx.orderId(), "INTEGRATOR_SHIPMENT", "Spedizione " + shipment.shipmentId() + " creata tramite il connettore integrator");
        return shipment;
    }
}
