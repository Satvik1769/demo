package com.tomato.security;

import com.tomato.common.ApiException;
import com.tomato.common.Settings;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Fixed one minute window per key, shared by all instances through Redis. */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final StringRedisTemplate redis;
    private final Settings settings;

    public RateLimiter(StringRedisTemplate redis, Settings settings) {
        this.redis = redis;
        this.settings = settings;
    }

    public void check(String limitSetting, String subject) {
        long count;
        int limit;
        try {
            limit = settings.number(limitSetting);
            String key = "rate:" + limitSetting + ":" + subject + ":" + System.currentTimeMillis() / WINDOW.toMillis();
            count = redis.opsForValue().increment(key);
            if (count == 1) {
                redis.expire(key, WINDOW.multipliedBy(2));
            }
        } catch (RuntimeException e) {
            // never block real traffic because the limiter is unavailable
            log.warn("Rate limiter skipped: {}", e.toString());
            return;
        }
        if (count > limit) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests, slow down");
        }
    }
}
