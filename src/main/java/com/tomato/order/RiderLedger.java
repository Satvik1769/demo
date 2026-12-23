package com.tomato.order;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** A rider's load counter. The guarded update makes over-capacity assignment impossible. */
@Repository
public class RiderLedger {

    private final JdbcClient jdbc;

    public RiderLedger(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean take(UUID riderId) {
        return jdbc.sql("UPDATE riders SET active_orders = active_orders + 1 WHERE user_id = ? AND active_orders < capacity")
                .param(riderId).update() == 1;
    }

    public void release(UUID riderId) {
        jdbc.sql("UPDATE riders SET active_orders = active_orders - 1 WHERE user_id = ? AND active_orders > 0")
                .param(riderId).update();
    }
}
