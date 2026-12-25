package com.tomato.support;

import com.tomato.location.RiderLocations;
import com.tomato.order.OrderRepository;
import com.tomato.security.Actor;
import com.tomato.security.RateLimiter;
import com.tomato.security.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SupportController {

    private static final int OPS_PAGE = 500;

    record AskRequest(@NotBlank @Size(max = 500) String question, UUID orderId) {
    }

    record DelayRow(UUID orderId, String status, DelayClassifier.Delay delay) {
    }

    private final SupportService support;
    private final DelayClassifier classifier;
    private final OrderRepository orders;
    private final RateLimiter limiter;

    public SupportController(SupportService support, DelayClassifier classifier, OrderRepository orders,
                             RateLimiter limiter) {
        this.support = support;
        this.classifier = classifier;
        this.orders = orders;
        this.limiter = limiter;
    }

    @PostMapping("/api/support/ask")
    SupportService.Answer ask(@AuthenticationPrincipal Actor actor, @Valid @RequestBody AskRequest body) {
        limiter.check("rate.support_per_minute", actor.id().toString());
        return support.ask(actor, body.question(), body.orderId());
    }

    /** Open orders that are running late, with the classified reason, for ops. */
    @GetMapping("/api/admin/delays")
    List<DelayRow> delays(@AuthenticationPrincipal Actor actor) {
        actor.require(Role.ADMIN);
        return orders.open(OPS_PAGE).stream()
                .map(o -> new DelayRow(o.id(), o.status().name(), classifier.classify(o)))
                .filter(r -> r.delay().late())
                .toList();
    }
}
