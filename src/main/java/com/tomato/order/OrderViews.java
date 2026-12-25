package com.tomato.order;

import com.tomato.common.Geo;
import com.tomato.location.RiderLocations;
import com.tomato.tracking.EtaEstimator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
public class OrderViews {

    private static final Logger log = LoggerFactory.getLogger(OrderViews.class);

    private final RiderLocations locations;
    private final EtaEstimator eta;
    private final JsonMapper json;

    public OrderViews(RiderLocations locations, EtaEstimator eta, JsonMapper json) {
        this.locations = locations;
        this.eta = eta;
        this.json = json;
    }

    public OrderView of(Order order) {
        Geo.Point rider = null;
        if (order.riderId() != null && !order.status().isTerminal()) {
            try {
                rider = locations.find(order.riderId()).orElse(null);
            } catch (RuntimeException e) {
                log.warn("Rider location unavailable for order {}: {}", order.id(), e.toString());
            }
        }
        return new OrderView(order.id(), order.status(), order.total(), order.customerId(), order.restaurantId(),
                order.riderId(), json.readTree(order.items()), order.drop(), order.paidAt() != null,
                order.createdAt(), rider, eta.seconds(order, rider));
    }
}
