package com.tomato.common;

import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Business configuration from app_settings, cached briefly so SQL changes apply without a restart. */
@Component
public class Settings {

    private record Snapshot(Map<String, String> values, long loadedAt) {
    }

    private final JdbcClient jdbc;
    private final long cacheMs;
    private volatile Snapshot snapshot;

    public Settings(JdbcClient jdbc, @Value("${tomato.settings.cache-ms}") long cacheMs) {
        this.jdbc = jdbc;
        this.cacheMs = cacheMs;
    }

    public String text(String key) {
        Snapshot current = snapshot;
        if (current == null || System.currentTimeMillis() - current.loadedAt() > cacheMs) {
            current = new Snapshot(load(), System.currentTimeMillis());
            snapshot = current;
        }
        String value = current.values().get(key);
        if (value == null) {
            throw new IllegalStateException("Missing setting " + key);
        }
        return value;
    }

    public int number(String key) {
        return Integer.parseInt(text(key).trim());
    }

    public double decimal(String key) {
        return Double.parseDouble(text(key).trim());
    }

    private Map<String, String> load() {
        return jdbc.sql("SELECT key, value FROM app_settings")
                .query((rs, i) -> Map.entry(rs.getString(1), rs.getString(2)))
                .list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }
}
