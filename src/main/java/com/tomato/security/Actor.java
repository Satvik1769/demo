package com.tomato.security;

import com.tomato.common.ApiException;
import java.util.UUID;

/** The authenticated caller. */
public record Actor(UUID id, Role role) {

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }

    public void require(Role required) {
        if (role != required) {
            throw ApiException.forbidden();
        }
    }

    /** Passes for the user with this id and role, or an admin. */
    public void requireSelf(Role required, UUID userId) {
        if (!isAdmin() && (role != required || !id.equals(userId))) {
            throw ApiException.forbidden();
        }
    }
}
