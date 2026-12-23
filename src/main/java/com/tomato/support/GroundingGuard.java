package com.tomato.support;

import com.tomato.order.OrderStatus;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** Rejects a model reply that claims a stage the order has not reached. */
@Component
public class GroundingGuard {

    private static final Map<OrderStatus, Pattern> CLAIMS = Map.of(
            OrderStatus.DELIVERED, Pattern.compile("\\b(has been|was|is) delivered\\b", Pattern.CASE_INSENSITIVE),
            OrderStatus.PICKED_UP, Pattern.compile("\\b(picked up|on (its|the) way|out for delivery)\\b",
                    Pattern.CASE_INSENSITIVE),
            OrderStatus.CANCELLED, Pattern.compile("\\b(has been|was|is) cancell?ed\\b", Pattern.CASE_INSENSITIVE));

    private static final Pattern NEGATION = Pattern.compile("\\b(not|n't|never|yet to)\\b|n't", Pattern.CASE_INSENSITIVE);

    public boolean isGrounded(String answer, OrderStatus actual) {
        for (String sentence : answer.split("(?<=[.!?])\\s+")) {
            boolean negated = NEGATION.matcher(sentence).find();
            for (var claim : CLAIMS.entrySet()) {
                boolean alreadyTrue = claim.getKey() == actual
                        || (claim.getKey() == OrderStatus.PICKED_UP && actual == OrderStatus.DELIVERED);
                if (!alreadyTrue && !negated && claim.getValue().matcher(sentence).find()) {
                    return false;
                }
            }
        }
        return true;
    }
}
