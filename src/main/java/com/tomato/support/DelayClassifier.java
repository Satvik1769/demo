package com.tomato.support;

import com.tomato.common.Settings;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import java.time.Duration;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Deterministic: the reason comes from the order's own timestamps and the delay.* thresholds. */
@Component
public class DelayClassifier {

    public record Delay(String code, boolean late, long secondsInStage, String opsDescription,
                        String customerMessage) {
    }

    private record Stage(String code, Instant since, String thresholdSetting) {
    }

    private static final String NONE = "NONE";

    private final Settings settings;
    private final OrderRepository orders;
    private final JdbcClient jdbc;

    public DelayClassifier(Settings settings, OrderRepository orders, JdbcClient jdbc) {
        this.settings = settings;
        this.orders = orders;
        this.jdbc = jdbc;
    }

    public Delay classify(Order order) {
        Stage stage = stage(order);
        if (stage == null) {
            return delay(order.cancelledAt() != null ? "CANCELLED" : NONE, false, 0);
        }
        long waited = Duration.between(stage.since(), Instant.now()).toSeconds();
        boolean late = waited > settings.number(stage.thresholdSetting());
        return delay(late ? stage.code() : NONE, late, waited);
    }

    private Stage stage(Order o) {
        return switch (o.status()) {
            case PLACED -> o.paidAt() == null
                    ? new Stage("PAYMENT_PENDING", o.createdAt(), "delay.accept_seconds")
                    : new Stage("RESTAURANT_NOT_ACCEPTED", o.paidAt(), "delay.accept_seconds");
            case ACCEPTED -> new Stage("KITCHEN_SLOW", o.acceptedAt(), "delay.prep_seconds");
            case READY -> o.riderId() != null
                    ? new Stage("RIDER_SLOW_PICKUP", o.assignedAt(), "delay.pickup_seconds")
                    : new Stage(waitingForRider(o), o.readyAt(), "delay.assign_seconds");
            case PICKED_UP -> new Stage("TRANSIT_SLOW", o.pickedUpAt(), "delay.transit_seconds");
            case DELIVERED, CANCELLED -> null;
        };
    }

    private String waitingForRider(Order order) {
        boolean offered = orders.events(order.id()).stream().anyMatch(e -> "OFFERED".equals(e.event()));
        return offered ? "RIDERS_NOT_RESPONDING" : "NO_RIDER_AVAILABLE";
    }

    private Delay delay(String code, boolean late, long seconds) {
        return jdbc.sql("SELECT ops_description, customer_message FROM delay_reasons WHERE code = ?")
                .param(code)
                .query((rs, i) -> new Delay(code, late, seconds, rs.getString(1), rs.getString(2)))
                .single();
    }
}
