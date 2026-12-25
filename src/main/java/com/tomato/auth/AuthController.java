package com.tomato.auth;

import com.tomato.common.ApiException;
import com.tomato.common.Geo;
import com.tomato.security.RateLimiter;
import com.tomato.security.Role;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    record RegisterRequest(@NotNull Role role, @NotBlank @Size(max = 100) String name,
                           @NotBlank @Email String email, @NotBlank @Size(min = 8, max = 72) String password,
                           @DecimalMin("-85") @DecimalMax("85") Double lat,
                           @DecimalMin("-180") @DecimalMax("180") Double lng,
                           @Min(1) @Max(10) Integer capacity) {
    }

    record LoginRequest(@NotBlank String email, @NotBlank String password) {
    }

    private static final int DEFAULT_CAPACITY = 1;

    private final AuthService auth;
    private final RateLimiter limiter;

    public AuthController(AuthService auth, RateLimiter limiter) {
        this.auth = auth;
        this.limiter = limiter;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    AuthService.Session register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        limiter.check("rate.auth_per_minute", request.getRemoteAddr());
        if (body.role() == Role.ADMIN) {
            throw ApiException.forbidden();
        }
        Geo.Point location = body.lat() == null || body.lng() == null ? null : new Geo.Point(body.lat(), body.lng());
        int capacity = body.capacity() == null ? DEFAULT_CAPACITY : body.capacity();
        return auth.register(body.role(), body.name(), body.email(), body.password(), location, capacity);
    }

    @PostMapping("/login")
    AuthService.Session login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        limiter.check("rate.auth_per_minute", request.getRemoteAddr());
        return auth.login(body.email(), body.password());
    }
}
