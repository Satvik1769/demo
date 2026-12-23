package com.tomato.dispatch;

import com.tomato.common.Settings;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processes one queue entry per transaction. Lock order: job, order, rider. An order has at most one live
 * offer, and a rider is offered only work that fits next to what they carry and have pending.
 */
@Service
public class Dispatcher {

    private final DispatchRepository repository;
    private final OrderRepository orders;
    private final CandidateRanker ranker;
    private final Settings settings;

    public Dispatcher(DispatchRepository repository, OrderRepository orders, CandidateRanker ranker,
                      Settings settings) {
        this.repository = repository;
        this.orders = orders;
        this.ranker = ranker;
        this.settings = settings;
    }

    /** Returns false when nothing was due. */
    @Transactional
    public boolean processNext() {
        var claimed = repository.claimDueJob();
        if (claimed.isEmpty()) {
            return false;
        }
        DispatchRepository.Job job = claimed.get();
        UUID orderId = job.orderId();
        Order order = orders.lock(orderId).orElseThrow();
        if (order.riderId() != null || order.status() != OrderStatus.READY) {
            repository.removeJob(orderId);
            return true;
        }
        var live = repository.liveOffer(orderId);
        if (live.isPresent()) {
            if (!live.get().expired()) {
                repository.reschedule(orderId, live.get().expiresAt());
                return true;
            }
            repository.setOfferStatus(live.get().id(), "EXPIRED");
            orders.addEvent(orderId, "OFFER_EXPIRED", null);
        }
        offerToNext(order, job);
        return true;
    }

    private void offerToNext(Order order, DispatchRepository.Job job) {
        Set<UUID> tried = repository.ridersOfferedSince(order.id(), job.cycleStartedAt());
        int timeout = settings.number("dispatch.offer_timeout_seconds");
        for (UUID riderId : ranker.rank(order, tried)) {
            var load = repository.lockRider(riderId);
            if (load.isPresent() && load.get().hasRoom()) {
                repository.createOffer(order.id(), riderId, timeout);
                orders.addEvent(order.id(), "OFFERED", riderId);
                repository.rescheduleIn(order.id(), timeout);
                return;
            }
        }
        // everyone nearby has had a turn: start over so they can be asked again
        if (!tried.isEmpty()) {
            repository.restartCycle(order.id());
        }
        repository.rescheduleIn(order.id(), settings.number("dispatch.retry_seconds"));
    }
}
