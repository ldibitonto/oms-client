package com.cliente.oms;

import com.omsflow.schema.FulfillmentOrder;
import com.omsflow.schema.OrderSummary;
import com.omsflow.schema.SapMessage__c;
import com.omsflow.sdk.Log;
import com.omsflow.sdk.OmsExtension;
import com.omsflow.sdk.api.OrderApi;
import com.omsflow.sdk.data.Database;
import com.omsflow.sdk.rest.RestEndpoint;
import com.omsflow.sdk.rest.RestException;
import com.omsflow.sdk.rest.RestRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ESEMPIO di servizio REST ({@code @RestEndpoint}): API esposte dal cliente verso SAP (l'equivalente di una classe
 * Apex @RestResource). Usa l'oggetto custom {@code SapMessage__c} e il campo {@code FulfillmentOrder.sapDocument},
 * definiti in {@code src/main/oms/objects} e {@code src/main/oms/fields}.
 * Raggiungibili su http://localhost:8080/api/ext/... con l'header X-Api-Key.
 * Nessun accesso diretto al database: i record si leggono e scrivono con {@link Database} e le classi dello Schema
 * ({@code FulfillmentOrder}, {@code OrderSummary}, {@code SapMessage__c}); lo stato del fulfillment order si cambia
 * con il suo setter e {@code db.update}, che applica le regole del prodotto.
 * Nella piattaforma compare in Servizi → "Integrazione SAP": da lì si prova, si leggono i log ({@link Log})
 * e si scarica la collection Postman.
 */
@OmsExtension(value = "Integrazione SAP", description = "API per SAP: avanzamento dei fulfillment order e situazione degli ordini")
public class SapIntegrationApi {

    private static final Set<String> STATUSES = Set.of(FulfillmentOrder.Status.PICKED, FulfillmentOrder.Status.PACKED,
            FulfillmentOrder.Status.SHIPPED, FulfillmentOrder.Status.CANCELLED);

    private final Database db;
    private final OrderApi orders;
    private final Log log;

    public SapIntegrationApi(Database db, OrderApi orders, Log log) {
        this.db = db;
        this.orders = orders;
        this.log = log;
    }

    /** Messaggio di SAP: avanzamento di un fulfillment order. */
    public record SapStatusUpdate(String foNumber, String status, String carrier, String trackingNumber, String sapDocument, String note) {}

    public record SapStatusResult(String foNumber, String status, String orderNumber, String orderStatus, String sapDocument, String message) {}

    @RestEndpoint(method = "POST", path = "/sap/fulfillment-status",
            description = "SAP notifica l'avanzamento di un fulfillment order (PICKED, PACKED, SHIPPED, CANCELLED)",
            example = """
                    {"foNumber": "IT-100001-F001", "status": "SHIPPED", "carrier": "BRT", "trackingNumber": "BRT0001",
                     "sapDocument": "8000001234", "note": "spedito dal magazzino di Verona"}""")
    public SapStatusResult updateStatus(SapStatusUpdate in, RestRequest req) {
        log.info("Messaggio SAP da {}: {} → {}", req.caller(), in == null ? null : in.foNumber(), in == null ? null : in.status());
        String status = validate(in);

        // 1. il fulfillment order (404 se non esiste)
        FulfillmentOrder fo = db.one(FulfillmentOrder.foNumber.eq(in.foNumber().trim()));
        log.debug("FO {} trovato: stato attuale {}", fo.getFoNumber(), fo.getStatus());

        // 2. un solo update: lo stato passa dalle regole del prodotto (transizioni ammesse, quantità, flow di cattura
        //    su SHIPPED), carrier e tracking sono i dettagli della spedizione, sapDocument un campo del cliente
        fo.setStatus(status);
        if (!blank(in.carrier())) fo.setCarrier(in.carrier());
        if (!blank(in.trackingNumber())) fo.setTrackingNumber(in.trackingNumber());
        if (!blank(in.sapDocument())) fo.setSapDocument(in.sapDocument());
        db.update(fo);

        // 3. il messaggio ricevuto, tracciato nell'oggetto custom SapMessage__c, e una riga nella cronologia dell'ordine
        db.insert(new SapMessage__c()
                .setOrderId(fo.getOrderId())
                .setName(fo.getFoNumber() + " → " + status)
                .setDirection(SapMessage__c.Direction.IN)
                .setStatus(status)
                .setCaller(req.caller())
                .setPayload(req.body()));
        orders.log(fo.getOrderId(), "SAP_STATUS", "SAP: " + fo.getFoNumber() + " " + status
                + (blank(in.trackingNumber()) ? "" : " (tracking " + in.trackingNumber() + ")"));

        OrderSummary order = db.one(OrderSummary.orderId.eq(fo.getOrderId()));
        log.info("FO {} ora {}; ordine {} {}", fo.getFoNumber(), fo.getStatus(), order.getOrderNumber(), order.getStatus());
        return new SapStatusResult(fo.getFoNumber(), fo.getStatus(), order.getOrderNumber(), order.getStatus(),
                fo.getSapDocument(), "Aggiornamento ricevuto");
    }

    public record OrderStatus(String orderNumber, String status, BigDecimal totalAmount, List<FoStatus> fulfillmentOrders, long sapMessages) {}

    public record FoStatus(String foNumber, String status, String location, String trackingNumber, String sapDocument) {}

    @RestEndpoint(method = "GET", path = "/sap/orders/{orderNumber}",
            description = "Situazione di un ordine per SAP: stato, righe e fulfillment order")
    public OrderStatus order(RestRequest req) {
        String number = req.pathParam("orderNumber");
        log.info("SAP chiede la situazione dell'ordine {}", number);
        OrderSummary order = db.one(OrderSummary.orderNumber.eq(number));
        List<FoStatus> fos = db.list(FulfillmentOrder.orderId.eq(order.getOrderId())).stream()
                .map(f -> new FoStatus(f.getFoNumber(), f.getStatus(), f.getLocationCode(), f.getTrackingNumber(), f.getSapDocument()))
                .toList();
        return new OrderStatus(order.getOrderNumber(), order.getStatus(), order.getTotalAmount(), fos,
                db.count(SapMessage__c.orderId.eq(order.getOrderId())));
    }

    /** Regole del cliente sul messaggio: restituisce lo stato normalizzato. */
    private static String validate(SapStatusUpdate in) {
        if (in == null || blank(in.foNumber())) throw RestException.badRequest("foNumber obbligatorio");
        String status = blank(in.status()) ? "" : in.status().trim().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(status)) throw RestException.badRequest("status deve essere uno tra " + STATUSES);
        if (FulfillmentOrder.Status.SHIPPED.equals(status) && blank(in.trackingNumber())) {
            throw RestException.unprocessable("trackingNumber obbligatorio quando status = SHIPPED");
        }
        return status;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
