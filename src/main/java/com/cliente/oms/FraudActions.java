package com.cliente.oms;

import com.omsflow.schema.Case;
import com.omsflow.schema.OrderItemSummary;
import com.omsflow.schema.OrderSummary;
import com.omsflow.sdk.ActionContext;
import com.omsflow.sdk.ActionParam;
import com.omsflow.sdk.InvocableAction;
import com.omsflow.sdk.OmsExtension;
import com.omsflow.sdk.api.OrderApi;
import com.omsflow.sdk.api.SettingsApi;
import com.omsflow.sdk.data.Database;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * ESEMPIO di custom method ({@code @InvocableAction}): punteggio antifrode calcolato in Java e messa in attesa
 * dell'ordine. Mostra:
 * <ul>
 *   <li>le API della piattaforma ricevute nel costruttore ({@link Database}, {@link OrderApi}, {@link SettingsApi});</li>
 *   <li>gli oggetti tipizzati dello Schema ({@code OrderSummary}, {@code OrderItemSummary}, {@code Case}): si leggono
 *       con {@code db.one(...)} / {@code db.list(...)}, si modificano con i setter e si salvano con {@code db.update(...)};</li>
 *   <li>input e output come record, con {@code @ActionParam} per l'etichetta nel designer;</li>
 *   <li>un'impostazione del cliente ({@code src/main/oms/settings/custom.fraud.threshold.json}) e un campo
 *       personalizzato ({@code src/main/oms/fields/OrderSummary.fraudScore.json}) deployati insieme al codice;</li>
 *   <li>l'uso da un flow: {@code src/main/oms/flows/fraud-check.json} sul punto di estensione beforeRouting.</li>
 * </ul>
 * Le azioni compaiono nella palette del designer (categoria "Antifrode") e sono invocabili anche via
 * POST /api/actions/FraudScore.
 */
@OmsExtension("Antifrode")
public class FraudActions {

    private static final Set<String> RISKY_COUNTRIES = Set.of("NG", "RU", "KP");

    private final Database db;
    private final OrderApi orders;
    private final SettingsApi settings;

    /** Le API della piattaforma arrivano dal costruttore. */
    public FraudActions(Database db, OrderApi orders, SettingsApi settings) {
        this.db = db;
        this.orders = orders;
        this.settings = settings;
    }

    public record ScoreInput(
            @ActionParam(label = "Soglia", help = "Vuoto = impostazione custom.fraud.threshold (default 70)") Integer threshold) {}

    public record Score(int score, boolean risky, String reasons) {}

    @InvocableAction(name = "FraudScore", label = "Punteggio antifrode", category = "Antifrode",
            description = "Calcola un punteggio 0-100 da importo, paese, email e quantità. risky = punteggio sopra soglia.")
    public Score score(ScoreInput in, ActionContext ctx) {
        OrderSummary order = db.one(OrderSummary.orderId.eq(ctx.orderId()));
        List<OrderItemSummary> items = db.list(OrderItemSummary.orderSummaryId.eq(order.getId()));

        int score = 0;
        List<String> reasons = new ArrayList<>();
        BigDecimal total = order.getTotalAmount() == null ? BigDecimal.ZERO : order.getTotalAmount();
        if (total.compareTo(new BigDecimal("500")) > 0) { score += 40; reasons.add("importo > 500"); }
        else if (total.compareTo(new BigDecimal("200")) > 0) { score += 20; reasons.add("importo > 200"); }
        String country = order.getShippingCountry();
        if (country != null && RISKY_COUNTRIES.contains(country.toUpperCase(Locale.ROOT))) { score += 40; reasons.add("paese a rischio"); }
        String email = order.getCustomerEmail() == null ? "" : order.getCustomerEmail().toLowerCase(Locale.ROOT);
        if (email.endsWith("@mailinator.com") || email.endsWith("@example.org")) { score += 30; reasons.add("email usa e getta"); }
        int quantity = items.stream().mapToInt(i -> i.getQuantityOrdered().intValue()).sum();
        if (quantity >= 10) { score += 20; reasons.add("quantità elevata"); }
        score = Math.min(score, 100);
        int threshold = in.threshold() != null ? in.threshold() : (int) settings.number("custom.fraud.threshold", 70);

        order.setFraudScore(score);   // campo personalizzato OrderSummary.fraudScore, definito in src/main/oms/fields
        db.update(order);
        return new Score(score, score >= threshold, reasons.isEmpty() ? "nessun indicatore" : String.join(", ", reasons));
    }

    public record HoldInput(@ActionParam(label = "Motivo", defaultValue = "${score.reasons}") String reason) {}

    public record HoldResult(String caseRef) {}

    @InvocableAction(name = "HoldForFraudReview", label = "Blocca per verifica antifrode", category = "Antifrode",
            description = "Mette l'ordine ON_HOLD, scrive in cronologia e apre un case per l'operatore.")
    public HoldResult hold(HoldInput in, ActionContext ctx) {
        OrderSummary order = db.one(OrderSummary.orderId.eq(ctx.orderId()));
        order.setStatus(OrderSummary.Status.ON_HOLD);   // lo stato passa dalle regole del prodotto (evento OrderSummary.StatusChanged)
        db.update(order);
        orders.log(ctx.orderId(), "FRAUD_HOLD", "Ordine bloccato per verifica antifrode: " + in.reason());

        // un solo case per motivo: il motore può rieseguire il custom method dopo un errore
        String subject = "Verifica antifrode: " + in.reason();
        Case open = db.first(Case.orderId.eq(ctx.orderId()).and(Case.subject.eq(subject)))
                .orElseGet(() -> db.insert(new Case()
                        .setOrderId(ctx.orderId())
                        .setSubject(subject)
                        .setPriority(Case.Priority.HIGH)
                        .setOrigin("Custom method")));
        return new HoldResult(open.getCaseNumber());
    }
}
