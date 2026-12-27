package com.tomato;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Runs the whole application against real Postgres and Redis. The data in both is wiped before each test. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DATABASE_URL:jdbc:postgresql://localhost:5432/tomato_test}",
        "spring.data.redis.url=${TEST_REDIS_URL:redis://localhost:6379/1}",
        "tomato.eval.enabled=true",
        "tomato.payment.webhook-secret=whsec_test",
        "tomato.settings.cache-ms=0",
        "tomato.support.api-key=",
        "tomato.support.openai.api-key="
})
abstract class ApiTestSupport {

    static final double LAT = 12.9716;
    static final double LNG = 77.5946;

    record Response(int status, JsonNode body) {
    }

    record User(String id, String token) {
    }

    record Actors(List<User> riders, List<User> restaurants, List<User> customers) {
    }

    @LocalServerPort
    int port;
    @Autowired
    JsonMapper json;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    StringRedisTemplate redis;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void reset() {
        jdbc.sql("TRUNCATE users, riders, orders, order_events, offers, dispatch_jobs, payment_events CASCADE").update();
        redis.execute((org.springframework.data.redis.core.RedisCallback<Object>) c -> {
            c.serverCommands().flushDb();
            return null;
        });
        setting("dispatch.offer_timeout_seconds", "30");
    }

    void setting(String key, String value) {
        jdbc.sql("UPDATE app_settings SET value = ? WHERE key = ?").params(value, key).update();
    }

    Response call(String method, String path, User user, Object body, Map<String, String> headers) {
        try {
            String payload = body == null ? "" : body instanceof String s ? s : json.writeValueAsString(body);
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(payload));
            if (user != null) {
                request.header("Authorization", "Bearer " + user.token());
            }
            headers.forEach(request::header);
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(),
                    response.body().isBlank() ? json.createObjectNode() : json.readTree(response.body()));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Response post(String path, User user, Object body) {
        return call("POST", path, user, body, Map.of());
    }

    Response get(String path, User user) {
        return call("GET", path, user, null, Map.of());
    }

    Actors actors(int riders, int customers, int capacity) {
        JsonNode body = post("/api/eval/actors", null, Map.of("riders", riders, "restaurants", 1,
                "customers", customers, "near", Map.of("lat", LAT, "lng", LNG), "rider_capacity", capacity)).body();
        return new Actors(users(body.get("riders")), users(body.get("restaurants")), users(body.get("customers")));
    }

    private static List<User> users(JsonNode array) {
        List<User> result = new ArrayList<>();
        array.forEach(n -> result.add(new User(n.get("id").asString(), n.get("token").asString())));
        return result;
    }

    Response createOrder(Actors actors, String key) {
        return call("POST", "/api/orders", actors.customers().get(0), orderBody(actors, 2),
                Map.of("Idempotency-Key", key));
    }

    Object orderBody(Actors actors, int quantity) {
        return Map.of("restaurant_id", actors.restaurants().get(0).id(),
                "items", List.of(Map.of("name", "Dosa", "qty", quantity, "price", 90)));
    }

    Response webhook(String eventId, String orderId, Object amount, String secret) {
        String body = json.writeValueAsString(Map.of("id", eventId, "type", "payment.succeeded",
                "data", Map.of("order_id", orderId, "amount", amount)));
        long t = Instant.now().getEpochSecond();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = HexFormat.of().formatHex(mac.doFinal((t + "." + body).getBytes(StandardCharsets.UTF_8)));
            return call("POST", "/api/payments/webhook", null, body,
                    Map.of("X-Signature", "t=" + t + ",v1=" + signature));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    Response status(String orderId, User user, String status) {
        return post("/api/orders/" + orderId + "/status", user, Map.of("status", status));
    }

    String readyOrder(Actors actors) {
        JsonNode order = createOrder(actors, UUID.randomUUID().toString()).body();
        String id = order.get("id").asString();
        webhook("evt_" + id, id, order.get("total").decimalValue(), "whsec_test");
        status(id, actors.restaurants().get(0), "ACCEPTED");
        status(id, actors.restaurants().get(0), "READY");
        return id;
    }

    void ping(User rider, double lat) {
        post("/api/riders/" + rider.id() + "/location", rider, Map.of("lat", lat, "lng", LNG));
    }

    JsonNode offers(User rider) {
        return get("/api/riders/" + rider.id() + "/offers", rider).body().get("offers");
    }

    Response accept(User rider, String offerId) {
        return post("/api/riders/" + rider.id() + "/offers/" + offerId + "/accept", rider, null);
    }

    static <T> T await(Supplier<T> probe) {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            T value = probe.get();
            if (value != null) {
                return value;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Condition not met in 10 seconds");
    }
}
