package com.tomato.location;

import com.tomato.common.Geo;
import com.tomato.security.Actor;
import com.tomato.security.RateLimiter;
import com.tomato.security.Role;
import com.tomato.tracking.TrackingPublisher;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LocationController {

    record Ping(@NotNull @DecimalMin("-85") @DecimalMax("85") Double lat,
                @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }

    private final RiderLocations locations;
    private final TrackingPublisher tracking;
    private final RateLimiter limiter;

    public LocationController(RiderLocations locations, TrackingPublisher tracking, RateLimiter limiter) {
        this.locations = locations;
        this.tracking = tracking;
        this.limiter = limiter;
    }

    @PostMapping("/api/riders/{id}/location")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ping(@AuthenticationPrincipal Actor actor, @PathVariable UUID id, @Valid @RequestBody Ping body) {
        actor.requireSelf(Role.RIDER, id);
        limiter.check("rate.location_per_minute", id.toString());
        Geo.Point point = new Geo.Point(body.lat(), body.lng());
        locations.update(id, point);
        tracking.riderMoved(id, point);
    }
}
