package com.tomato.location;

import com.tomato.common.Geo;
import com.tomato.common.Settings;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.data.redis.domain.geo.GeoShape;
import org.springframework.stereotype.Component;

/** Redis GEO for positions plus a sorted set of last-seen times. A ping never touches Postgres. */
@Component
public class RedisRiderLocations implements RiderLocations {

    private static final String POSITIONS = "riders:geo";
    private static final String LAST_SEEN = "riders:seen";

    private static final RedisScript<Long> PING = new DefaultRedisScript<>("""
            redis.call('GEOADD', KEYS[1], ARGV[1], ARGV[2], ARGV[3])
            redis.call('ZADD', KEYS[2], ARGV[4], ARGV[3])
            return 1
            """, Long.class);

    // atomic, so a rider who pings during the sweep is never evicted
    private static final RedisScript<Long> EVICT = new DefaultRedisScript<>("""
            local stale = redis.call('ZRANGEBYSCORE', KEYS[2], '-inf', ARGV[1], 'LIMIT', 0, 1000)
            for _, id in ipairs(stale) do
              redis.call('ZREM', KEYS[1], id)
              redis.call('ZREM', KEYS[2], id)
            end
            return #stale
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Settings settings;

    public RedisRiderLocations(StringRedisTemplate redis, Settings settings) {
        this.redis = redis;
        this.settings = settings;
    }

    @Override
    public void update(UUID riderId, Geo.Point point) {
        redis.execute(PING, List.of(POSITIONS, LAST_SEEN), String.valueOf(point.lng()), String.valueOf(point.lat()),
                riderId.toString(), String.valueOf(System.currentTimeMillis()));
    }

    @Override
    public Optional<Geo.Point> find(UUID riderId) {
        if (!isFresh(riderId.toString())) {
            return Optional.empty();
        }
        List<Point> points = redis.opsForGeo().position(POSITIONS, riderId.toString());
        return points == null || points.isEmpty() || points.get(0) == null ? Optional.empty()
                : Optional.of(new Geo.Point(points.get(0).getY(), points.get(0).getX()));
    }

    @Override
    public List<Nearby> nearest(Geo.Point centre, double radiusMetres, int limit) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().search(POSITIONS,
                GeoReference.fromCoordinate(centre.lng(), centre.lat()),
                GeoShape.byRadius(new Distance(radiusMetres / 1000, Metrics.KILOMETERS)),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().sortAscending().limit(limit));
        if (results == null) {
            return List.of();
        }
        var found = results.getContent();
        if (found.isEmpty()) {
            return List.of();
        }
        // one round trip for all last-seen times
        List<Double> seen = redis.opsForZSet().score(LAST_SEEN,
                found.stream().map(r -> (Object) r.getContent().getName()).toArray());
        return IntStream.range(0, found.size())
                .filter(i -> isRecent(seen.get(i)))
                .mapToObj(i -> new Nearby(UUID.fromString(found.get(i).getContent().getName()),
                        found.get(i).getDistance().getValue() * 1000))
                .toList();
    }

    @Override
    public int evictSilent(Duration silence) {
        Long evicted = redis.execute(EVICT, List.of(POSITIONS, LAST_SEEN),
                String.valueOf(System.currentTimeMillis() - silence.toMillis()));
        return evicted == null ? 0 : evicted.intValue();
    }

    private boolean isFresh(String riderId) {
        return isRecent(redis.opsForZSet().score(LAST_SEEN, riderId));
    }

    private boolean isRecent(Double seen) {
        return seen != null && System.currentTimeMillis() - seen.longValue()
                < settings.number("location.offline_after_seconds") * 1000L;
    }
}
