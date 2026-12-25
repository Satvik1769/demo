package com.tomato.order;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.tomato.common.ApiException;
import com.tomato.common.Geo;
import com.tomato.security.Actor;
import com.tomato.security.RateLimiter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private static final int MAX_KEY_LENGTH = 200;

    record ItemRequest(@NotBlank @Size(max = 200) String name,
                       @JsonAlias("quantity") @Min(1) @Max(100) int qty,
                       @NotNull @DecimalMin("0") @DecimalMax("100000") BigDecimal price) {
    }

    record PointRequest(@NotNull @DecimalMin("-85") @DecimalMax("85") Double lat,
                        @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }

    record CreateRequest(@NotNull @JsonAlias("restaurantId") UUID restaurantId,
                         @NotEmpty List<@Valid @NotNull ItemRequest> items,
                         @JsonAlias({"drop", "dropoff", "delivery_location"}) @Valid PointRequest delivery) {
    }

    record StatusRequest(@NotNull OrderStatus status) {
    }

    private final OrderService service;
    private final OrderViews views;
    private final RateLimiter limiter;

    public OrderController(OrderService service, OrderViews views, RateLimiter limiter) {
        this.service = service;
        this.views = views;
        this.limiter = limiter;
    }

    /** 201 for a new order, 200 with the original order when the key is replayed. */
    @PostMapping
    ResponseEntity<OrderView> create(@AuthenticationPrincipal Actor actor,
                                     @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                     @Valid @RequestBody CreateRequest body) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw ApiException.badRequest("An Idempotency-Key header of at most 200 characters is required");
        }
        limiter.check("rate.orders_per_minute", actor.id().toString());
        Geo.Point drop = body.delivery() == null ? null
                : new Geo.Point(body.delivery().lat(), body.delivery().lng());
        List<OrderService.Item> items = body.items().stream()
                .map(i -> new OrderService.Item(i.name(), i.qty(), i.price()))
                .toList();
        var created = service.create(actor, key, new OrderService.NewOrder(body.restaurantId(), items, drop));
        return ResponseEntity.status(created.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(views.of(created.order()));
    }

    @PostMapping("/{id}/status")
    OrderView status(@AuthenticationPrincipal Actor actor, @PathVariable UUID id,
                     @Valid @RequestBody StatusRequest body) {
        return views.of(service.changeStatus(actor, id, body.status()));
    }

    @GetMapping("/{id}")
    OrderView get(@AuthenticationPrincipal Actor actor, @PathVariable UUID id) {
        return views.of(service.view(actor, id));
    }
}
