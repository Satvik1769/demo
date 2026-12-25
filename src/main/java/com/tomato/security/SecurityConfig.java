package com.tomato.security;

import com.tomato.common.ErrorBody;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

@Configuration
public class SecurityConfig {

    private static final String BEARER = "Bearer ";
    private static final String STREAM_SUFFIX = "/track";

    private static final String[] PUBLIC_PATHS = {
            "/", "/health", "/docs", "/docs/**", "/swagger-ui/**", "/v3/api-docs/**",
            "/api/auth/**", "/api/eval/**", "/api/payments/webhook", "/error"
    };

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain chain(HttpSecurity http, TokenService tokens, JsonMapper json) throws Exception {
        return http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) ->
                                write(res, json, 401, "UNAUTHORIZED", "A valid bearer token is required"))
                        .accessDeniedHandler((req, res, ex) ->
                                write(res, json, 403, "FORBIDDEN", "You may not perform this action")))
                .addFilterBefore(jwtFilter(tokens), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    private static OncePerRequestFilter jwtFilter(TokenService tokens) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain next)
                    throws ServletException, IOException {
                String token = bearer(request);
                if (token != null) {
                    try {
                        SecurityContextHolder.getContext().setAuthentication(
                                new UsernamePasswordAuthenticationToken(tokens.parse(token), null, List.of()));
                    } catch (RuntimeException invalid) {
                        SecurityContextHolder.clearContext();
                    }
                }
                next.doFilter(request, response);
            }
        };
    }

    private static String bearer(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER)) {
            return header.substring(BEARER.length());
        }
        // browsers' EventSource cannot set headers, so the tracking stream also takes a query parameter
        return request.getRequestURI().endsWith(STREAM_SUFFIX) ? request.getParameter("access_token") : null;
    }

    private static void write(HttpServletResponse response, JsonMapper json, int status, String code, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(json.writeValueAsString(ErrorBody.of(code, message)));
    }
}
