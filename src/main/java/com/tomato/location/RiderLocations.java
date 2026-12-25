package com.tomato.location;

import com.tomato.common.Geo;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Live rider positions. Only riders that pinged recently are visible. */
public interface RiderLocations {

    record Nearby(UUID riderId, double metres) {
    }

    void update(UUID riderId, Geo.Point point);

    Optional<Geo.Point> find(UUID riderId);

    /** Nearest first. */
    List<Nearby> nearest(Geo.Point centre, double radiusMetres, int limit);

    int evictSilent(Duration silence);
}
