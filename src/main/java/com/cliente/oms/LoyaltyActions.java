package com.cliente.oms;

import com.omsflow.schema.OrderSummary;
import com.omsflow.sdk.ActionContext;
import com.omsflow.sdk.ActionParam;
import com.omsflow.sdk.InvocableAction;
import com.omsflow.sdk.NonRetryableActionException;
import com.omsflow.sdk.OmsExtension;
import com.omsflow.sdk.api.OrderApi;
import com.omsflow.sdk.data.Database;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * ESEMPIO minimo di custom method: accredito punti fedeltà in un campo personalizzato dell'OrderSummary.
 * Il flow {@code src/main/oms/flows/loyalty-points.json} (punto di estensione afterOrderSummaryCreated) calcola i
 * punti con Get Records, Assignment e Decision e poi chiama questa azione.
 * Ogni nuova classe {@code @OmsExtension} del progetto viene deployata insieme alle altre.
 */
@OmsExtension("Loyalty")
public class LoyaltyActions {

    private final Database db;
    private final OrderApi orders;

    public LoyaltyActions(Database db, OrderApi orders) {
        this.db = db;
        this.orders = orders;
    }

    public record PointsInput(@ActionParam(label = "Punti", required = true, help = "Es. ${vars.points}") BigDecimal points) {}

    public record PointsOutput(int points) {}

    @InvocableAction(name = "AddLoyaltyPoints", label = "Accredita punti fedeltà", category = "Loyalty",
            description = "Arrotonda i punti all'intero e li salva nel campo personalizzato OrderSummary.loyaltyPoints.")
    public PointsOutput add(PointsInput in, ActionContext ctx) {
        if (in.points() == null || in.points().signum() < 0) throw new NonRetryableActionException("Punti non validi: " + in.points());
        int points = in.points().setScale(0, RoundingMode.DOWN).intValue();

        OrderSummary order = db.one(OrderSummary.orderId.eq(ctx.orderId()));
        order.setLoyaltyPoints(points);   // campo personalizzato OrderSummary.loyaltyPoints (src/main/oms/fields)
        db.update(order);
        orders.log(ctx.orderId(), "LOYALTY_POINTS", points + " punti fedeltà accreditati");
        return new PointsOutput(points);
    }
}
