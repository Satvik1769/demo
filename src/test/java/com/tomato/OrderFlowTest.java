package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class OrderFlowTest extends ApiTestSupport {

    @Test
    void sameIdempotencyKeyNeverCreatesASecondOrder() {
        Actors actors = actors(0, 1, 2);
        Response first = createOrder(actors, "key-1");
        Response replay = createOrder(actors, "key-1");
        Response reused = call("POST", "/api/orders", actors.customers().get(0), orderBody(actors, 5),
                Map.of("Idempotency-Key", "key-1"));

        assertThat(first.status()).isEqualTo(201);
        assertThat(replay.status()).isEqualTo(200);
        assertThat(replay.body().get("id")).isEqualTo(first.body().get("id"));
        assertThat(reused.status()).isEqualTo(409);
        assertThat(jdbc.sql("SELECT count(*) FROM orders").query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void forgedReplayedAndWrongAmountWebhooksAreRejected() {
        Actors actors = actors(0, 1, 2);
        String id = createOrder(actors, "k").body().get("id").asString();

        assertThat(status(id, actors.restaurants().get(0), "ACCEPTED").body().at("/error/code").asString())
                .isEqualTo("PAYMENT_REQUIRED");
        assertThat(webhook("evt_1", id, 180, "wrong_secret").status()).isEqualTo(401);
        assertThat(webhook("evt_1", id, 1, "whsec_test").status()).isEqualTo(422);
        assertThat(webhook("evt_1", id, 180, "whsec_test").status()).isEqualTo(200);
        assertThat(webhook("evt_1", id, 180, "whsec_test").status()).isEqualTo(409);
        assertThat(status(id, actors.restaurants().get(0), "ACCEPTED").status()).isEqualTo(200);
    }

    @Test
    void illegalTransitionsAndWrongRolesAreRejected() {
        Actors actors = actors(0, 2, 2);
        String id = createOrder(actors, "k").body().get("id").asString();

        assertThat(status(id, actors.restaurants().get(0), "DELIVERED").status()).isEqualTo(409);
        assertThat(status(id, actors.customers().get(0), "ACCEPTED").status()).isEqualTo(403);
        assertThat(get("/api/orders/" + id, actors.customers().get(1)).status()).isEqualTo(404);
        assertThat(get("/api/orders/" + id, null).status()).isEqualTo(401);
        assertThat(status(id, actors.customers().get(0), "CANCELLED").status()).isEqualTo(200);
        assertThat(status(id, actors.restaurants().get(0), "ACCEPTED").status()).isEqualTo(409);
    }

    @Test
    void deliversAnOrderWhileStreamingIt() throws Exception {
        Actors actors = actors(1, 1, 2);
        User rider = actors.riders().get(0);
        User customer = actors.customers().get(0);
        ping(rider, LAT);
        String id = readyOrder(actors);

        HttpRequest track = HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/orders/" + id + "/track?access_token=" + customer.token())).build();
        var stream = HttpClient.newHttpClient().send(track, HttpResponse.BodyHandlers.ofInputStream());
        StringBuilder received = new StringBuilder();
        Thread reader = new Thread(() -> {
            try (var lines = new BufferedReader(new InputStreamReader(stream.body()))) {
                lines.lines().forEach(line -> received.append(line).append('\n'));
            } catch (Exception ignored) {
                // stream closed
            }
        });
        reader.start();

        JsonNode offer = await(() -> offers(rider).isEmpty() ? null : offers(rider).get(0));
        assertThat(accept(rider, offer.get("offer_id").asString()).status()).isEqualTo(200);
        assertThat(accept(rider, offer.get("offer_id").asString()).status()).isEqualTo(200);
        ping(rider, LAT + 0.001);
        assertThat(status(id, rider, "PICKED_UP").status()).isEqualTo(200);
        ping(rider, LAT + 0.002);
        assertThat(status(id, rider, "DELIVERED").status()).isEqualTo(200);
        reader.join(5_000);

        assertThat(received.toString())
                .contains("event:snapshot", "event:location", "event:status", "eta_seconds", "DELIVERED");
        assertThat(jdbc.sql("SELECT active_orders FROM riders").query(Integer.class).single()).isZero();
    }

    @Test
    void supportAnswersFromTheRealOrder() {
        Actors actors = actors(0, 1, 2);
        createOrder(actors, "k");

        JsonNode answer = post("/api/support/ask", actors.customers().get(0),
                Map.of("question", "Where is my order?")).body();

        assertThat(answer.get("source").asString()).isEqualTo("rules");
        assertThat(answer.at("/facts/status").asString()).isEqualTo("PLACED");
        assertThat(answer.get("answer").asString()).startsWith("Your order is placed.");
    }
}
