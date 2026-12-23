package com.tomato.support;

import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.tracking.EtaEstimator;
import com.tomato.location.RiderLocations;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** The only data the assistant ever sees: a read-only view of one order. */
@Component
public class OrderFacts {

    public record Facts(UUID orderId, OrderStatus status, boolean paid, boolean riderAssigned, Long etaSeconds,
                        String delayCode, boolean late, String explanation, List<OrderRepository.Event> timeline) {
    }

    private final DelayClassifier classifier;
    private final EtaEstimator eta;
    private final RiderLocations locations;
    private final OrderRepository orders;

    public OrderFacts(DelayClassifier classifier, EtaEstimator eta, RiderLocations locations,
                      OrderRepository orders) {
        this.classifier = classifier;
        this.eta = eta;
        this.locations = locations;
        this.orders = orders;
    }

    public Facts of(Order order) {
        var rider = order.riderId() == null ? null : locations.find(order.riderId()).orElse(null);
        DelayClassifier.Delay delay = classifier.classify(order);
        return new Facts(order.id(), order.status(), order.paidAt() != null, order.riderId() != null,
                eta.seconds(order, rider), delay.code(), delay.late(), delay.customerMessage(),
                orders.events(order.id()));
    }
}
