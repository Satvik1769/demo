package com.tomato.order;

import java.util.UUID;

/** Published inside a transaction; listeners react after commit. */
public record OrderChanged(UUID orderId, OrderStatus status, UUID riderId, String event) {
}
