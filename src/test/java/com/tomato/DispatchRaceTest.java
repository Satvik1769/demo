package com.tomato;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class DispatchRaceTest extends ApiTestSupport {

    @Test
    void parallelDispatchAndAcceptsNeverOverloadARiderOrShareAnOrder() throws Exception {
        Actors actors = actors(5, 1, 2);
        actors.riders().forEach(r -> ping(r, LAT));
        IntStream.range(0, 30).forEach(i -> readyOrder(actors));
        await(() -> pending() == 10 ? true : null);
        Thread.sleep(500);
        assertThat(pending()).isEqualTo(10); // 5 riders x capacity 2, and not one offer more

        // every offer is accepted three times at once
        List<Runnable> accepts = new ArrayList<>();
        for (User rider : actors.riders()) {
            for (JsonNode offer : offers(rider)) {
                String offerId = offer.get("offer_id").asString();
                IntStream.range(0, 3).forEach(i -> accepts.add(() -> accept(rider, offerId)));
            }
        }
        var pool = Executors.newFixedThreadPool(30);
        pool.invokeAll(accepts.stream().map(Executors::callable).toList());
        pool.shutdown();

        assertThat(count("SELECT count(*) FROM orders WHERE rider_id IS NOT NULL")).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM riders WHERE active_orders > capacity")).isZero();
        assertThat(count("SELECT sum(active_orders) FROM riders")).isEqualTo(10);
    }

    @Test
    void anUnansweredOfferMovesOnAndTheLateAcceptFails() {
        setting("dispatch.offer_timeout_seconds", "2");
        Actors actors = actors(2, 1, 1);
        User near = actors.riders().get(0);
        User far = actors.riders().get(1);
        ping(near, LAT);
        ping(far, LAT + 0.02);
        String id = readyOrder(actors);

        String lateOffer = await(() -> offers(near).isEmpty() ? null : offers(near).get(0).get("offer_id").asString());
        JsonNode next = await(() -> offers(far).isEmpty() ? null : offers(far).get(0));

        Response late = accept(near, lateOffer);
        assertThat(late.status()).isEqualTo(409);
        assertThat(late.body().at("/error/code").asString()).isEqualTo("OFFER_EXPIRED");
        assertThat(next.get("order_id").asString()).isEqualTo(id);
        assertThat(accept(far, next.get("offer_id").asString()).status()).isEqualTo(200);
    }

    private int pending() {
        return count("SELECT count(*) FROM offers WHERE status = 'PENDING'");
    }

    private int count(String sql) {
        return jdbc.sql(sql).query(Integer.class).single();
    }
}
