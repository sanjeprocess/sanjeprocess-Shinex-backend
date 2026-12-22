package com.hsb.hris.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.Date;
import java.util.Map;

@Component
public class JwtUtil {

    @Value("${jwt.secret}")
    private String secret;

    @Value("${jwt.expiration-ms}")
    private long expirationMs;

    private javax.crypto.SecretKey key;

    // The secret that used to be written in application.properties: it is public, so it is never used
    private static final String OLD_PUBLIC_SECRET = "shinex_hris_super_secret_jwt_key_2026_at_least_32_bytes_long";

    @PostConstruct
    public void init() {
        if (secret == null || secret.isBlank() || OLD_PUBLIC_SECRET.equals(secret.trim())) {
            // No private JWT_SECRET set on the server: use a random one, so nobody can make a login token.
            // Users log in again after each restart; set JWT_SECRET (64+ random characters) to keep logins.
            byte[] random = new byte[64];
            new java.security.SecureRandom().nextBytes(random);
            this.key = Keys.hmacShaKeyFor(random);
            org.slf4j.LoggerFactory.getLogger(JwtUtil.class)
                    .warn("JWT_SECRET is not set: a random signing key is used. Set JWT_SECRET on the server.");
            return;
        }
        if (secret.getBytes(java.nio.charset.StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("JWT_SECRET must contain at least 32 bytes.");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public String generateToken(String username) {
        return generateToken(username, "ADMIN");
    }

    public String generateToken(String username, String role) {
        Date now = new Date();
        Date exp = new Date(now.getTime() + expirationMs);
        return Jwts.builder()
                .subject(username)
                .claims(Map.of("role", role != null ? role : "ADMIN"))
                .issuedAt(now)
                .expiration(exp)
                .signWith(key)
                .compact();
    }

    public boolean validateToken(String token) {
        try {
            Jwts.parser().verifyWith(key).build().parseSignedClaims(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public String getUsername(String token) {
        Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return claims.getSubject();
    }

    public String getRole(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            Object role = claims.get("role");
            return role != null ? role.toString() : "ADMIN";
        } catch (Exception e) {
            return "ADMIN";
        }
    }
}
