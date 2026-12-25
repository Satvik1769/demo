package com.tomato.tracking;

import com.tomato.common.Geo;
import com.tomato.order.OrderChanged;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes changes after commit. Keeps a rider -> active orders set in Redis so a ping can be routed without a
 * database query. Tracking problems are logged and never fail the order flow.
 */
@Component
public class TrackingPublisher {

    private static final Logger log = LoggerFactory.getLogger(TrackingPublisher.class);

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public TrackingPublisher(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    @TransactionalEventListener
    void onOrderChanged(OrderChanged change) {
        try {
            if (change.riderId() != null) {
                if (change.status().isTerminal()) {
                    redis.opsForSet().remove(key(change.riderId()), change.orderId().toString());
                } else {
                    redis.opsForSet().add(key(change.riderId()), change.orderId().toString());
                }
            }
            publish(new TrackingMessage(change.orderId(), TrackingMessage.STATUS, change.event(), null));
        } catch (RuntimeException e) {
            log.warn("Could not publish change of order {}: {}", change.orderId(), e.toString());
        }
    }

    public void riderMoved(UUID riderId, Geo.Point point) {
        try {
            Set<String> orderIds = redis.opsForSet().members(key(riderId));
            if (orderIds != null) {
                orderIds.forEach(id -> publish(
                        new TrackingMessage(UUID.fromString(id), TrackingMessage.LOCATION, null, point)));
            }
        } catch (RuntimeException e) {
            log.warn("Could not publish location of rider {}: {}", riderId, e.toString());
        }
    }

    private void publish(TrackingMessage message) {
        redis.convertAndSend(TrackingMessage.CHANNEL, json.writeValueAsString(message));
    }

    private static String key(UUID riderId) {
        return "rider:" + riderId + ":orders";
    }
}
