package com.tomato.dispatch;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class DispatchRepository {

    public record Job(UUID orderId, Instant cycleStartedAt) {
    }

    public record LiveOffer(UUID id, Instant expiresAt, boolean expired) {
    }

    public record Load(int capacity, int active, int pending) {
        public boolean hasRoom() {
            return active + pending < capacity;
        }
    }

    public record Offer(UUID id, UUID orderId, UUID riderId, String status, boolean expired) {
    }

    public record OfferSummary(UUID offerId, UUID orderId, Instant expiresAt) {
    }

    private final JdbcClient jdbc;

    public DispatchRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** SKIP LOCKED lets any number of workers and instances drain the queue without sharing a job. */
    public Optional<Job> claimDueJob() {
        return jdbc.sql("""
                        SELECT order_id, cycle_started_at FROM dispatch_jobs
                        WHERE run_at <= clock_timestamp() ORDER BY run_at LIMIT 1 FOR UPDATE SKIP LOCKED
                        """)
                .query((rs, i) -> new Job(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant()))
                .optional();
    }

    public void reschedule(UUID orderId, Instant runAt) {
        jdbc.sql("UPDATE dispatch_jobs SET run_at = ? WHERE order_id = ?")
                .params(Timestamp.from(runAt), orderId).update();
    }

    public void rescheduleIn(UUID orderId, int seconds) {
        jdbc.sql("UPDATE dispatch_jobs SET run_at = clock_timestamp() + make_interval(secs => ?) WHERE order_id = ?")
                .params(seconds, orderId).update();
    }

    public void restartCycle(UUID orderId) {
        jdbc.sql("UPDATE dispatch_jobs SET cycle_started_at = clock_timestamp() WHERE order_id = ?")
                .param(orderId).update();
    }

    public void removeJob(UUID orderId) {
        jdbc.sql("DELETE FROM dispatch_jobs WHERE order_id = ?").param(orderId).update();
    }

    public int queueDepth() {
        return jdbc.sql("SELECT count(*) FROM dispatch_jobs j JOIN orders o ON o.id = j.order_id WHERE o.rider_id IS NULL")
                .query(Integer.class).single();
    }

    public Optional<LiveOffer> liveOffer(UUID orderId) {
        return jdbc.sql("""
                        SELECT id, expires_at, expires_at <= clock_timestamp() AS expired
                        FROM offers WHERE order_id = ? AND status = 'PENDING'
                        """)
                .param(orderId)
                .query((rs, i) -> new LiveOffer(rs.getObject("id", UUID.class),
                        rs.getTimestamp("expires_at").toInstant(), rs.getBoolean("expired")))
                .optional();
    }

    public Set<UUID> ridersOfferedSince(UUID orderId, Instant since) {
        return Set.copyOf(jdbc.sql("SELECT rider_id FROM offers WHERE order_id = ? AND created_at >= ?")
                .params(orderId, Timestamp.from(since)).query(UUID.class).list());
    }

    /** Unlocked snapshot used only to rank candidates. */
    public Map<UUID, Load> loads(Collection<UUID> riderIds) {
        if (riderIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                        SELECT r.user_id, r.capacity, r.active_orders,
                               (SELECT count(*) FROM offers f WHERE f.rider_id = r.user_id AND f.status = 'PENDING') AS pending
                        FROM riders r WHERE r.user_id IN (:ids)
                        """)
                .param("ids", riderIds)
                .query((rs, i) -> Map.entry(rs.getObject("user_id", UUID.class),
                        new Load(rs.getInt("capacity"), rs.getInt("active_orders"), rs.getInt("pending"))))
                .list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * Locks the rider and re-reads the load under the lock. A rider being considered by another worker is
     * skipped rather than waited for.
     */
    public Optional<Load> lockRider(UUID riderId) {
        boolean locked = jdbc.sql("SELECT user_id FROM riders WHERE user_id = ? FOR UPDATE SKIP LOCKED")
                .param(riderId).query(UUID.class).optional().isPresent();
        return locked ? Optional.ofNullable(loads(List.of(riderId)).get(riderId)) : Optional.empty();
    }

    public void createOffer(UUID orderId, UUID riderId, int timeoutSeconds) {
        jdbc.sql("""
                        INSERT INTO offers (id, order_id, rider_id, status, expires_at)
                        VALUES (?,?,?,'PENDING', clock_timestamp() + make_interval(secs => ?))
                        """)
                .params(UUID.randomUUID(), orderId, riderId, timeoutSeconds).update();
    }

    public void setOfferStatus(UUID offerId, String status) {
        jdbc.sql("UPDATE offers SET status = ? WHERE id = ?").params(status, offerId).update();
    }

    public Optional<Offer> findOffer(UUID offerId) {
        return jdbc.sql("""
                        SELECT id, order_id, rider_id, status, expires_at <= clock_timestamp() AS expired
                        FROM offers WHERE id = ?
                        """)
                .param(offerId)
                .query((rs, i) -> new Offer(rs.getObject("id", UUID.class), rs.getObject("order_id", UUID.class),
                        rs.getObject("rider_id", UUID.class), rs.getString("status"), rs.getBoolean("expired")))
                .optional();
    }

    public List<OfferSummary> openOffers(UUID riderId) {
        return jdbc.sql("""
                        SELECT id, order_id, expires_at FROM offers
                        WHERE rider_id = ? AND status = 'PENDING' AND expires_at > clock_timestamp()
                        ORDER BY created_at
                        """)
                .param(riderId)
                .query((rs, i) -> new OfferSummary(rs.getObject("id", UUID.class),
                        rs.getObject("order_id", UUID.class), rs.getTimestamp("expires_at").toInstant()))
                .list();
    }
}
