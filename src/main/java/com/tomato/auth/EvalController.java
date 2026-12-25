package com.tomato.auth;

import com.tomato.common.Geo;
import com.tomato.security.Role;
import com.tomato.security.TokenService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Test hook for automated evaluation. Exists only when EVAL_ENABLED=true. */
@RestController
@ConditionalOnProperty(name = "tomato.eval.enabled", havingValue = "true")
public class EvalController {

    private static final double SCATTER_DEGREES = 0.005;

    record Near(@NotNull Double lat, @NotNull Double lng) {
    }

    record ActorsRequest(@Min(0) @Max(2000) int riders, @Min(0) @Max(2000) int restaurants,
                         @Min(0) @Max(2000) int customers, @NotNull @Valid Near near,
                         @Min(1) @Max(10) Integer riderCapacity) {
    }

    record RiderActor(UUID id, String token, int capacity) {
    }

    record PlainActor(UUID id, String token) {
    }

    record ActorsResponse(List<RiderActor> riders, List<PlainActor> restaurants, List<PlainActor> customers) {
    }

    private final UserRepository users;
    private final TokenService tokens;

    public EvalController(UserRepository users, TokenService tokens) {
        this.users = users;
        this.tokens = tokens;
    }

    @PostMapping("/api/eval/actors")
    @Transactional
    ActorsResponse actors(@Valid @RequestBody ActorsRequest request) {
        int capacity = request.riderCapacity() == null ? 2 : request.riderCapacity();
        // riders get no seeded position: they are online only once they ping
        List<RiderActor> riders = IntStream.range(0, request.riders()).mapToObj(i -> {
            UUID id = users.create(Role.RIDER, "Rider " + i, null, null, null);
            users.createRiderProfile(id, capacity);
            return new RiderActor(id, tokens.issue(id, Role.RIDER), capacity);
        }).toList();
        return new ActorsResponse(riders,
                create(Role.RESTAURANT, request.restaurants(), request.near()),
                create(Role.CUSTOMER, request.customers(), request.near()));
    }

    private List<PlainActor> create(Role role, int count, Near near) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return IntStream.range(0, count).mapToObj(i -> {
            Geo.Point point = new Geo.Point(near.lat() + random.nextDouble(-SCATTER_DEGREES, SCATTER_DEGREES),
                    near.lng() + random.nextDouble(-SCATTER_DEGREES, SCATTER_DEGREES));
            UUID id = users.create(role, role.name() + " " + i, null, null, point);
            return new PlainActor(id, tokens.issue(id, role));
        }).toList();
    }
}
