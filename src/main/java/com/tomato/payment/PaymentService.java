package com.tomato.payment;

import com.tomato.common.ApiException;
import com.tomato.order.Order;
import com.tomato.order.OrderChanged;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PaymentService {

    private final OrderRepository orders;
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    public PaymentService(OrderRepository orders, JdbcClient jdbc, ApplicationEventPublisher events) {
        this.orders = orders;
        this.jdbc = jdbc;
        this.events = events;
    }

    /** The event id is the primary key, so a replayed event can never be applied twice. */
    @Transactional
    public String succeeded(String eventId, UUID orderId, BigDecimal amount) {
        Order order = orders.lock(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        if (order.total().compareTo(amount) != 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "AMOUNT_MISMATCH",
                    "Amount does not match the order total");
        }
        String outcome = order.status() == OrderStatus.CANCELLED ? "REFUND_REQUIRED"
                : order.paidAt() != null ? "ALREADY_PAID" : "PAID";
        int inserted = jdbc.sql("""
                        INSERT INTO payment_events (event_id, order_id, amount, outcome) VALUES (?,?,?,?)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                .params(eventId, orderId, amount, outcome).update();
        if (inserted == 0) {
            throw ApiException.conflict("DUPLICATE_EVENT", "This event was already processed");
        }
        if ("PAID".equals(outcome)) {
            orders.markPaid(orderId);
            orders.addEvent(orderId, "PAID", null);
            events.publishEvent(new OrderChanged(orderId, order.status(), order.riderId(), "PAID"));
        }
        return outcome;
    }
}
