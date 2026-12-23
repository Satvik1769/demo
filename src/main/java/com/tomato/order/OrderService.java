package com.tomato.order;

import com.tomato.auth.UserRepository;
import com.tomato.common.ApiException;
import com.tomato.common.Geo;
import com.tomato.common.Settings;
import com.tomato.dispatch.DispatchQueue;
import com.tomato.security.Actor;
import com.tomato.security.Role;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class OrderService {

    public record Item(String name, int qty, BigDecimal price) {
    }

    public record NewOrder(UUID restaurantId, List<Item> items, Geo.Point drop) {
    }

    public record Created(Order order, boolean replayed) {
    }

    private final OrderRepository orders;
    private final UserRepository users;
    private final TransitionPolicy transitions;
    private final RiderLedger riders;
    private final DispatchQueue queue;
    private final Settings settings;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;

    public OrderService(OrderRepository orders, UserRepository users, TransitionPolicy transitions,
                        RiderLedger riders, DispatchQueue queue, Settings settings,
                        ApplicationEventPublisher events, JsonMapper json) {
        this.orders = orders;
        this.users = users;
        this.transitions = transitions;
        this.riders = riders;
        this.queue = queue;
        this.settings = settings;
        this.events = events;
        this.json = json;
    }

    @Transactional
    public Created create(Actor actor, String key, NewOrder request) {
        actor.require(Role.CUSTOMER);
        if (request.items().size() > settings.number("order.max_items")) {
            throw ApiException.badRequest("Too many items");
        }
        String hash = hash(json.writeValueAsString(request));
        var existing = orders.findByKey(actor.id(), key);
        if (existing.isPresent()) {
            return replay(existing.get(), hash);
        }
        users.location(request.restaurantId(), Role.RESTAURANT)
                .orElseThrow(() -> ApiException.badRequest("restaurant_id is not a known restaurant"));
        Geo.Point drop = request.drop() != null ? request.drop()
                : users.location(actor.id(), Role.CUSTOMER)
                .orElseThrow(() -> ApiException.badRequest("A delivery location is required"));
        BigDecimal total = request.items().stream()
                .map(i -> i.price().multiply(BigDecimal.valueOf(i.qty())))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        UUID id = UUID.randomUUID();
        if (!orders.insert(id, actor.id(), request.restaurantId(), total,
                json.writeValueAsString(request.items()), drop, key, hash)) {
            // a parallel request with the same key won the race
            return replay(orders.findByKey(actor.id(), key).orElseThrow(), hash);
        }
        orders.addEvent(id, OrderStatus.PLACED.name(), actor.id());
        return new Created(orders.find(id).orElseThrow(), false);
    }

    public Order view(Actor actor, UUID orderId) {
        Order order = orders.find(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        requireParticipant(actor, order);
        return order;
    }

    @Transactional
    public Order changeStatus(Actor actor, UUID orderId, OrderStatus target) {
        Order order = orders.lock(orderId).orElseThrow(() -> ApiException.notFound("Order"));
        requireParticipant(actor, order);
        transitions.check(order.status(), target, actor.role());
        if (target == OrderStatus.ACCEPTED && order.paidAt() == null) {
            throw ApiException.conflict("PAYMENT_REQUIRED", "The order cannot be accepted before payment succeeds");
        }
        if (target == OrderStatus.PICKED_UP && order.riderId() == null) {
            throw new ApiException(HttpStatus.CONFLICT, "NO_RIDER", "No rider is assigned to this order");
        }
        orders.setStatus(orderId, target);
        orders.addEvent(orderId, target.name(), actor.id());
        if (target == OrderStatus.READY) {
            queue.enqueue(orderId);
        }
        if (target.isTerminal()) {
            queue.revokeOffers(orderId);
            if (order.riderId() != null) {
                riders.release(order.riderId());
            }
        }
        events.publishEvent(new OrderChanged(orderId, target, order.riderId(), target.name()));
        return orders.find(orderId).orElseThrow();
    }

    private static Created replay(Order existing, String hash) {
        if (!existing.requestHash().equals(hash)) {
            throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was used with a different request");
        }
        return new Created(existing, true);
    }

    /** Non participants get 404 so order ids cannot be probed. */
    private static void requireParticipant(Actor actor, Order order) {
        boolean allowed = switch (actor.role()) {
            case ADMIN -> true;
            case CUSTOMER -> actor.id().equals(order.customerId());
            case RESTAURANT -> actor.id().equals(order.restaurantId());
            case RIDER -> actor.id().equals(order.riderId());
        };
        if (!allowed) {
            throw ApiException.notFound("Order");
        }
    }

    private static String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
