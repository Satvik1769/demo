package com.tomato.tracking;

import com.tomato.common.Geo;
import com.tomato.common.Settings;
import com.tomato.order.Order;
import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Remaining kitchen time plus travel at average speed over an inflated straight line. */
@Component
public class EtaEstimator {

    private final Settings settings;

    public EtaEstimator(Settings settings) {
        this.settings = settings;
    }

    /** Null once the order is finished. The rider position may be null. */
    public Long seconds(Order order, Geo.Point rider) {
        if (order.status().isTerminal()) {
            return null;
        }
        if (order.pickedUpAt() != null) {
            return travel(rider == null ? order.pickup() : rider, order.drop());
        }
        long kitchen = order.readyAt() != null ? 0 : remainingPrep(order);
        long toRestaurant = rider != null ? travel(rider, order.pickup()) : settings.number("eta.assign_seconds");
        return Math.max(kitchen, toRestaurant) + travel(order.pickup(), order.drop());
    }

    private long remainingPrep(Order order) {
        long prep = settings.number("eta.prep_seconds");
        if (order.acceptedAt() == null) {
            return prep;
        }
        // never promise zero while the food is still cooking
        return Math.max(60, prep - Duration.between(order.acceptedAt(), Instant.now()).toSeconds());
    }

    private long travel(Geo.Point from, Geo.Point to) {
        double metresPerSecond = settings.decimal("eta.speed_kmph") / 3.6;
        return Math.round(Geo.metres(from, to) * settings.decimal("eta.road_factor") / metresPerSecond);
    }
}
