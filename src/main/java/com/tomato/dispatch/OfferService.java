package com.tomato.dispatch;

import com.tomato.common.ApiException;
import com.tomato.order.Order;
import com.tomato.order.OrderChanged;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import com.tomato.order.RiderLedger;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OfferService {

    public record Accepted(UUID offerId, UUID orderId) {
    }

    private final DispatchRepository repository;
    private final OrderRepository orders;
    private final RiderLedger riders;
    private final ApplicationEventPublisher events;

    public OfferService(DispatchRepository repository, OrderRepository orders, RiderLedger riders,
                        ApplicationEventPublisher events) {
        this.repository = repository;
        this.orders = orders;
        this.riders = riders;
        this.events = events;
    }

    /**
     * The order row lock serialises this against the dispatcher and against cancellation, so the offer is read
     * a second time once the lock is held.
     */
    @Transactional
    public Accepted accept(UUID riderId, UUID offerId) {
        var offer = repository.findOffer(offerId)
                .filter(o -> o.riderId().equals(riderId))
                .orElseThrow(() -> ApiException.notFound("Offer"));
        Order order = orders.lock(offer.orderId()).orElseThrow();
        offer = repository.findOffer(offerId).orElseThrow();
        if ("ACCEPTED".equals(offer.status())) {
            return new Accepted(offerId, order.id()); // retry of a successful accept
        }
        if (!"PENDING".equals(offer.status()) || offer.expired()) {
            throw ApiException.conflict("OFFER_EXPIRED", "This offer is no longer open");
        }
        if (order.status() != OrderStatus.READY || order.riderId() != null) {
            throw ApiException.conflict("ORDER_UNAVAILABLE", "This order no longer needs a rider");
        }
        if (!riders.take(riderId)) {
            throw ApiException.conflict("AT_CAPACITY", "You cannot carry another order");
        }
        if (!orders.assignRider(order.id(), riderId)) {
            throw ApiException.conflict("ORDER_UNAVAILABLE", "This order no longer needs a rider");
        }
        repository.setOfferStatus(offerId, "ACCEPTED");
        orders.addEvent(order.id(), "RIDER_ASSIGNED", riderId);
        events.publishEvent(new OrderChanged(order.id(), order.status(), riderId, "RIDER_ASSIGNED"));
        return new Accepted(offerId, order.id());
    }
}
