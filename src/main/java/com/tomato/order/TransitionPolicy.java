package com.tomato.order;

import com.tomato.common.ApiException;
import com.tomato.security.Role;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The state machine; its edges and who may take them are rows in order_transitions. */
@Component
public class TransitionPolicy {

    private final JdbcClient jdbc;

    public TransitionPolicy(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void check(OrderStatus from, OrderStatus to, Role role) {
        List<String> roles = jdbc.sql("SELECT role FROM order_transitions WHERE from_status = ? AND to_status = ?")
                .params(from.name(), to.name()).query(String.class).list();
        if (roles.isEmpty()) {
            throw ApiException.conflict("ILLEGAL_TRANSITION", "An order cannot go from " + from + " to " + to);
        }
        if (!roles.contains(role.name())) {
            throw ApiException.forbidden();
        }
    }
}
