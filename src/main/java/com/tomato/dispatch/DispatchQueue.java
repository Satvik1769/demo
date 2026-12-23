package com.tomato.dispatch;

import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Producer side of the queue. Joins the caller's transaction (transactional outbox). */
@Repository
public class DispatchQueue {

    public record Enqueued(UUID orderId) {
    }

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    public DispatchQueue(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    public void enqueue(UUID orderId) {
        jdbc.sql("INSERT INTO dispatch_jobs (order_id) VALUES (?) ON CONFLICT DO NOTHING").param(orderId).update();
        events.publishEvent(new Enqueued(orderId));
    }

    /** The job row itself is removed by the worker, which avoids lock cycles with this transaction. */
    public void revokeOffers(UUID orderId) {
        jdbc.sql("UPDATE offers SET status = 'REVOKED' WHERE order_id = ? AND status = 'PENDING'")
                .param(orderId).update();
    }
}
