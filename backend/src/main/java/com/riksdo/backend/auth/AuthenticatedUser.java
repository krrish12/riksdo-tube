package com.riksdo.backend.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

public final class AuthenticatedUser {
    private AuthenticatedUser() {}

    public static UUID require(HttpServletRequest request) {
        Object value = request.getAttribute(SessionAuthenticationFilter.USER_ID_ATTRIBUTE);
        if (value instanceof UUID userId) return userId;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in to use RIKSDO AI");
    }
}
