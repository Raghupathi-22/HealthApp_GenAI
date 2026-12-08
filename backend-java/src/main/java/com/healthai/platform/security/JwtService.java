package com.healthai.platform.security;

import com.healthai.platform.config.AppProperties;
import com.healthai.platform.domain.enums.Role;
import com.healthai.platform.exception.InvalidTokenException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues and verifies HS256 JWTs. Claims follow the integration contract:
 * {@code sub} = user id, {@code email}, {@code role} and {@code type} ({@code access} | {@code refresh}).
 * Refresh tokens additionally carry a random {@code jti} so every issued token is unique.
 */
@Service
public class JwtService {

    public static final String CLAIM_EMAIL = "email";
    public static final String CLAIM_ROLE = "role";
    public static final String CLAIM_TYPE = "type";
    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";
    private static final String ISSUER = "healthai-platform";

    private final SecretKey key;
    private final Duration accessTtl;
    private final Duration refreshTtl;
    private final Clock clock;

    public JwtService(AppProperties properties, Clock clock) {
        byte[] keyBytes = Decoders.BASE64.decode(properties.jwt().secret());
        if (keyBytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET must be a base64 encoded key of at least 256 bits");
        }
        this.key = Keys.hmacShaKeyFor(keyBytes);
        this.accessTtl = Duration.ofMinutes(properties.jwt().accessTtlMinutes());
        this.refreshTtl = Duration.ofDays(properties.jwt().refreshTtlDays());
        this.clock = clock;
    }

    public String generateAccessToken(UUID userId, String email, Role role) {
        return buildToken(userId, email, role, TYPE_ACCESS, accessTtl, UUID.randomUUID().toString());
    }

    public String generateRefreshToken(UUID userId, String email, Role role) {
        return buildToken(userId, email, role, TYPE_REFRESH, refreshTtl, UUID.randomUUID().toString());
    }

    /** Verifies signature, expiry and {@code type=access}; returns the principal encoded in the token. */
    public UserPrincipal parseAccessToken(String token) {
        Claims claims = parse(token, TYPE_ACCESS);
        return UserPrincipal.fromClaims(UUID.fromString(claims.getSubject()),
                claims.get(CLAIM_EMAIL, String.class), Role.valueOf(claims.get(CLAIM_ROLE, String.class)));
    }

    /** Verifies signature, expiry and {@code type=refresh}; returns the raw claims. */
    public Claims parseRefreshToken(String token) {
        return parse(token, TYPE_REFRESH);
    }

    public long getAccessTtlSeconds() {
        return accessTtl.toSeconds();
    }

    public Duration getRefreshTtl() {
        return refreshTtl;
    }

    private String buildToken(UUID userId, String email, Role role, String type, Duration ttl, String jti) {
        Instant now = clock.instant();
        return Jwts.builder()
                .id(jti)
                .issuer(ISSUER)
                .subject(userId.toString())
                .claim(CLAIM_EMAIL, email)
                .claim(CLAIM_ROLE, role.name())
                .claim(CLAIM_TYPE, type)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    private Claims parse(String token, String expectedType) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(ISSUER)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            if (!expectedType.equals(claims.get(CLAIM_TYPE, String.class))) {
                throw new InvalidTokenException("Token type is not '" + expectedType + "'");
            }
            if (claims.getSubject() == null || claims.get(CLAIM_ROLE, String.class) == null) {
                throw new InvalidTokenException("Token is missing required claims");
            }
            return claims;
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InvalidTokenException("Token is invalid or expired", ex);
        }
    }
}
