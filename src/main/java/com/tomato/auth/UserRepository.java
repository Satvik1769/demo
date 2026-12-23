package com.tomato.auth;

import com.tomato.common.Geo;
import com.tomato.security.Role;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    public record Credentials(UUID id, Role role, String passwordHash) {
    }

    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID create(Role role, String name, String email, String passwordHash, Geo.Point location) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO users (id, role, name, email, password_hash, lat, lng) VALUES (?,?,?,?,?,?,?)")
                .params(id, role.name(), name, email, passwordHash,
                        location == null ? null : location.lat(), location == null ? null : location.lng())
                .update();
        return id;
    }

    public void createRiderProfile(UUID userId, int capacity) {
        jdbc.sql("INSERT INTO riders (user_id, capacity) VALUES (?,?)").params(userId, capacity).update();
    }

    public Optional<Credentials> findByEmail(String email) {
        return jdbc.sql("SELECT id, role, password_hash FROM users WHERE email = ?")
                .param(email)
                .query((rs, i) -> new Credentials(rs.getObject("id", UUID.class),
                        Role.valueOf(rs.getString("role")), rs.getString("password_hash")))
                .optional();
    }

    /** Empty when there is no such user with that role; a user without coordinates yields empty too. */
    public Optional<Geo.Point> location(UUID id, Role role) {
        return jdbc.sql("SELECT lat, lng FROM users WHERE id = ? AND role = ? AND lat IS NOT NULL")
                .params(id, role.name())
                .query((rs, i) -> new Geo.Point(rs.getDouble(1), rs.getDouble(2)))
                .optional();
    }
}
