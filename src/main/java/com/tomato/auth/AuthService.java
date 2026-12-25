package com.tomato.auth;

import com.tomato.common.ApiException;
import com.tomato.common.Geo;
import com.tomato.security.Role;
import com.tomato.security.TokenService;
import java.util.Locale;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    public record Session(UUID id, String role, String token) {
    }

    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final TokenService tokens;

    public AuthService(UserRepository users, PasswordEncoder passwords, TokenService tokens) {
        this.users = users;
        this.passwords = passwords;
        this.tokens = tokens;
    }

    @Transactional
    public Session register(Role role, String name, String email, String password, Geo.Point location, int capacity) {
        if (role == Role.RESTAURANT && location == null) {
            throw ApiException.badRequest("A restaurant needs lat and lng");
        }
        try {
            UUID id = users.create(role, name, email.toLowerCase(Locale.ROOT), passwords.encode(password), location);
            if (role == Role.RIDER) {
                users.createRiderProfile(id, capacity);
            }
            return new Session(id, role.name(), tokens.issue(id, role));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("EMAIL_TAKEN", "That email is already registered");
        }
    }

    public Session login(String email, String password) {
        return users.findByEmail(email.toLowerCase(Locale.ROOT))
                .filter(c -> c.passwordHash() != null && passwords.matches(password, c.passwordHash()))
                .map(c -> new Session(c.id(), c.role().name(), tokens.issue(c.id(), c.role())))
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS",
                        "Email or password is wrong"));
    }
}
