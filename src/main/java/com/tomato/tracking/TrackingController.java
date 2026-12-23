package com.tomato.tracking;

import com.tomato.location.RiderLocations;
import com.tomato.order.Order;
import com.tomato.order.OrderService;
import com.tomato.security.Actor;
import io.swagger.v3.oas.annotations.Operation;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
public class TrackingController {

    private final OrderService orders;
    private final RiderLocations locations;
    private final TrackingHub hub;

    public TrackingController(OrderService orders, RiderLocations locations, TrackingHub hub) {
        this.orders = orders;
        this.locations = locations;
        this.hub = hub;
    }

    @GetMapping(value = "/api/orders/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Server-sent events: snapshot, status, location")
    SseEmitter track(@AuthenticationPrincipal Actor actor, @PathVariable UUID id) {
        Order order = orders.view(actor, id);
        var rider = order.riderId() == null ? null : locations.find(order.riderId()).orElse(null);
        return hub.subscribe(order, rider);
    }
}
