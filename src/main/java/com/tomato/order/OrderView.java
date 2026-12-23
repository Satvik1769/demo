package com.tomato.order;

import com.tomato.common.Geo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Order JSON returned by the API. */
public record OrderView(UUID id, OrderStatus status, BigDecimal total, UUID customerId, UUID restaurantId,
                        UUID riderId, JsonNode items, Geo.Point delivery, boolean paid, Instant createdAt,
                        Geo.Point riderLocation, Long etaSeconds) {
}
