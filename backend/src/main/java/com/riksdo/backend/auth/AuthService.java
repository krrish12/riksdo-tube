package com.riksdo.backend.auth;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

@Service
public class AuthService {
    private static final long SESSION_SECONDS = Duration.ofDays(30).toSeconds();
    private final JdbcTemplate jdbc;
    private final org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder passwords =
        new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12);
    private final SecureRandom random = new SecureRandom();

    public AuthService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public AuthDtos.AuthResponse register(AuthDtos.Credentials credentials) {
        String email = normalize(credentials.email());
        if (credentials.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password is too long when encoded");
        }
        UUID userId = UUID.randomUUID();
        int inserted = jdbc.update("""
            INSERT INTO app_users (id, email, password_hash) VALUES (?, ?, ?)
            ON CONFLICT (email) DO NOTHING
            """, userId, email, passwords.encode(credentials.password()));
        if (inserted == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists");
        }
        return createSession(userId, email);
    }

    @Transactional
    public AuthDtos.AuthResponse login(AuthDtos.Credentials credentials) {
        String email = normalize(credentials.email());
        List<UserRow> users = jdbc.query(
            "SELECT id, password_hash FROM app_users WHERE email = ?",
            (rs, row) -> new UserRow(rs.getObject("id", UUID.class), rs.getString("password_hash")), email);
        if (users.isEmpty()
            || credentials.password().getBytes(StandardCharsets.UTF_8).length > 72
            || !passwords.matches(credentials.password(), users.get(0).passwordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }
        return createSession(users.get(0).id(), email);
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken != null && !rawToken.isBlank()) {
            jdbc.update("DELETE FROM auth_sessions WHERE token_hash = ?", hash(rawToken));
        }
    }

    public UUID authenticate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return null;
        List<UUID> users = jdbc.query(
            "SELECT user_id FROM auth_sessions WHERE token_hash = ? AND expires_at > NOW()",
            (rs, row) -> rs.getObject("user_id", UUID.class), hash(rawToken));
        return users.isEmpty() ? null : users.get(0);
    }

    private AuthDtos.AuthResponse createSession(UUID userId, String email) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("INSERT INTO auth_sessions (token_hash, user_id, expires_at) VALUES (?, ?, NOW() + INTERVAL '30 days')",
            hash(token), userId);
        return new AuthDtos.AuthResponse(token, "Bearer", SESSION_SECONDS, email);
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record UserRow(UUID id, String passwordHash) {}
}
