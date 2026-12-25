package com.tomato.tracking;

import com.tomato.common.Geo;
import com.tomato.order.Order;
import com.tomato.order.OrderRepository;
import com.tomato.order.OrderStatus;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

/** Holds this instance's open SSE streams and feeds them from Redis pub/sub. */
@Component
public class TrackingHub {

    private static final Logger log = LoggerFactory.getLogger(TrackingHub.class);
    private static final long STREAM_TIMEOUT_MS = 30 * 60 * 1000L;

    private final Map<UUID, List<SseEmitter>> streams = new ConcurrentHashMap<>();
    private final OrderRepository orders;
    private final EtaEstimator eta;
    private final JsonMapper json;

    public TrackingHub(OrderRepository orders, EtaEstimator eta, JsonMapper json) {
        this.orders = orders;
        this.eta = eta;
        this.json = json;
    }

    public SseEmitter subscribe(Order order, Geo.Point rider) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        List<SseEmitter> list = streams.computeIfAbsent(order.id(), id -> new CopyOnWriteArrayList<>());
        list.add(emitter);
        Runnable remove = () -> drop(order.id(), emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        // re-read after registering so a change in between is not lost
        Order current = orders.find(order.id()).orElse(order);
        send(order.id(), emitter, "snapshot", payload(current, "SNAPSHOT", rider));
        if (current.status().isTerminal()) {
            emitter.complete();
        }
        return emitter;
    }

    void deliver(String raw) {
        TrackingMessage message = json.readValue(raw, TrackingMessage.class);
        List<SseEmitter> list = streams.get(message.orderId());
        if (list == null || list.isEmpty()) {
            return;
        }
        Order order = orders.find(message.orderId()).orElse(null);
        if (order == null) {
            return;
        }
        Map<String, Object> payload = payload(order, message.event(), message.location());
        for (SseEmitter emitter : list) {
            send(order.id(), emitter, message.type(), payload);
            if (order.status().isTerminal()) {
                emitter.complete();
            }
        }
    }

    @Scheduled(fixedDelayString = "PT15S")
    void heartbeat() {
        streams.forEach((id, list) -> list.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException | IllegalStateException e) {
                drop(id, emitter);
            }
        }));
    }

    private Map<String, Object> payload(Order order, String event, Geo.Point rider) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order_id", order.id());
        data.put("status", order.status());
        data.put("event", event);
        data.put("rider_id", order.riderId());
        data.put("rider_location", rider);
        // without a fresh position a picked-up order would be estimated from the restaurant, so say nothing
        data.put("eta_seconds", rider == null && order.status() == OrderStatus.PICKED_UP ? null
                : eta.seconds(order, rider));
        return data;
    }

    private void send(UUID orderId, SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(json.writeValueAsString(data)));
        } catch (IOException | IllegalStateException e) {
            drop(orderId, emitter);
        }
    }

    private void drop(UUID orderId, SseEmitter emitter) {
        streams.computeIfPresent(orderId, (id, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }

    @Configuration
    static class Listener {

        @Bean
        RedisMessageListenerContainer trackingListener(RedisConnectionFactory factory, TrackingHub hub) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(factory);
            container.addMessageListener((message, pattern) -> {
                try {
                    hub.deliver(new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8));
                } catch (RuntimeException e) {
                    log.warn("Tracking message dropped: {}", e.toString());
                }
            }, new ChannelTopic(TrackingMessage.CHANNEL));
            return container;
        }
    }
}
