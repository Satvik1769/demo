package com.tomato.order;

import com.tomato.common.Geo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Order(UUID id, UUID customerId, UUID restaurantId, UUID riderId, OrderStatus status,
                    BigDecimal total, String items, Geo.Point drop, Geo.Point pickup, String requestHash,
                    Instant createdAt, Instant paidAt, Instant acceptedAt, Instant readyAt, Instant assignedAt,
                    Instant pickedUpAt, Instant deliveredAt, Instant cancelledAt) {
}
