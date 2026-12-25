package com.tomato.order;

import com.tomato.common.Geo;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OrderRepository {

    private static final String SELECT = """
            SELECT o.*, r.lat AS pickup_lat, r.lng AS pickup_lng
            FROM orders o JOIN users r ON r.id = o.restaurant_id
            """;

    private final JdbcClient jdbc;

    public OrderRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns false when this customer already used the idempotency key; safe under concurrency. */
    public boolean insert(UUID id, UUID customerId, UUID restaurantId, BigDecimal total, String items,
                          Geo.Point drop, String key, String requestHash) {
        return jdbc.sql("""
                        INSERT INTO orders (id, customer_id, restaurant_id, status, total, items, drop_lat, drop_lng,
                                            idempotency_key, request_hash)
                        VALUES (?,?,?,?,?,?::jsonb,?,?,?,?)
                        ON CONFLICT ON CONSTRAINT one_order_per_key DO NOTHING
                        """)
                .params(id, customerId, restaurantId, OrderStatus.PLACED.name(), total, items,
                        drop.lat(), drop.lng(), key, requestHash)
                .update() == 1;
    }

    public Optional<Order> find(UUID id) {
        return jdbc.sql(SELECT + " WHERE o.id = ?").param(id).query(OrderRepository::map).optional();
    }

    /** Row lock that serialises every change to one order. */
    public Optional<Order> lock(UUID id) {
        return jdbc.sql(SELECT + " WHERE o.id = ? FOR UPDATE OF o").param(id).query(OrderRepository::map).optional();
    }

    public Optional<Order> findByKey(UUID customerId, String key) {
        return jdbc.sql(SELECT + " WHERE o.customer_id = ? AND o.idempotency_key = ?")
                .params(customerId, key).query(OrderRepository::map).optional();
    }

    public List<Order> recentOfCustomer(UUID customerId, int limit) {
        return jdbc.sql(SELECT + " WHERE o.customer_id = ? ORDER BY o.created_at DESC LIMIT ?")
                .params(customerId, limit).query(OrderRepository::map).list();
    }

    public List<Order> open(int limit) {
        return jdbc.sql(SELECT + " WHERE o.status NOT IN ('DELIVERED','CANCELLED') ORDER BY o.created_at LIMIT ?")
                .param(limit).query(OrderRepository::map).list();
    }

    public List<Order> activeOfRider(UUID riderId) {
        return jdbc.sql(SELECT + " WHERE o.rider_id = ? AND o.status NOT IN ('DELIVERED','CANCELLED')")
                .param(riderId).query(OrderRepository::map).list();
    }

    /** The timestamp column name comes from the enum mapping below, never from input. */
    public void setStatus(UUID id, OrderStatus status) {
        String column = switch (status) {
            case ACCEPTED -> "accepted_at";
            case READY -> "ready_at";
            case PICKED_UP -> "picked_up_at";
            case DELIVERED -> "delivered_at";
            case CANCELLED -> "cancelled_at";
            case PLACED -> throw new IllegalArgumentException("Orders are created as PLACED");
        };
        jdbc.sql("UPDATE orders SET status = ?, " + column + " = clock_timestamp() WHERE id = ?")
                .params(status.name(), id).update();
    }

    public boolean assignRider(UUID orderId, UUID riderId) {
        return jdbc.sql("UPDATE orders SET rider_id = ?, assigned_at = clock_timestamp() WHERE id = ? AND rider_id IS NULL")
                .params(riderId, orderId).update() == 1;
    }

    public void markPaid(UUID id) {
        jdbc.sql("UPDATE orders SET paid_at = clock_timestamp() WHERE id = ? AND paid_at IS NULL").param(id).update();
    }

    public void addEvent(UUID orderId, String event, UUID actorId) {
        jdbc.sql("INSERT INTO order_events (order_id, event, actor_id) VALUES (?,?,?)")
                .params(orderId, event, actorId).update();
    }

    public record Event(String event, Instant at) {
    }

    public List<Event> events(UUID orderId) {
        return jdbc.sql("SELECT event, at FROM order_events WHERE order_id = ? ORDER BY id")
                .param(orderId)
                .query((rs, i) -> new Event(rs.getString(1), rs.getTimestamp(2).toInstant()))
                .list();
    }

    private static Order map(ResultSet rs, int row) throws SQLException {
        return new Order(rs.getObject("id", UUID.class), rs.getObject("customer_id", UUID.class),
                rs.getObject("restaurant_id", UUID.class), rs.getObject("rider_id", UUID.class),
                OrderStatus.valueOf(rs.getString("status")), rs.getBigDecimal("total"), rs.getString("items"),
                new Geo.Point(rs.getDouble("drop_lat"), rs.getDouble("drop_lng")),
                new Geo.Point(rs.getDouble("pickup_lat"), rs.getDouble("pickup_lng")),
                rs.getString("request_hash"), instant(rs, "created_at"), instant(rs, "paid_at"),
                instant(rs, "accepted_at"), instant(rs, "ready_at"), instant(rs, "assigned_at"),
                instant(rs, "picked_up_at"), instant(rs, "delivered_at"), instant(rs, "cancelled_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
