package com.healthai.platform.security;

import com.healthai.platform.config.AppProperties;
import com.healthai.platform.domain.enums.Role;
import com.healthai.platform.exception.InvalidTokenException;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for JWT issuing/verification: contract claims, token type separation, expiry and signature checks.
 */
class JwtServiceTest {

    private static final String SECRET = Base64.getEncoder()
            .encodeToString("an-unit-test-secret-that-is-definitely-longer-than-256-bits!!".getBytes());
    private static final Instant NOW = Instant.parse("2025-03-10T10:00:00Z");

    private JwtService jwtService;
    private final UUID userId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(properties(SECRET), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void accessTokenRoundTripCarriesContractClaims() {
        String token = jwtService.generateAccessToken(userId, "demo@healthai.com", Role.PATIENT);

        UserPrincipal principal = jwtService.parseAccessToken(token);

        assertThat(principal.id()).isEqualTo(userId);
        assertThat(principal.email()).isEqualTo("demo@healthai.com");
        assertThat(principal.role()).isEqualTo(Role.PATIENT);
        assertThat(principal.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_PATIENT");
        assertThat(jwtService.getAccessTtlSeconds()).isEqualTo(900);
    }

    @Test
    void refreshTokenHasRefreshTypeAndUniqueId() {
        String first = jwtService.generateRefreshToken(userId, "demo@healthai.com", Role.ADMIN);
        String second = jwtService.generateRefreshToken(userId, "demo@healthai.com", Role.ADMIN);

        Claims claims = jwtService.parseRefreshToken(first);

        assertThat(first).isNotEqualTo(second);
        assertThat(claims.get(JwtService.CLAIM_TYPE, String.class)).isEqualTo("refresh");
        assertThat(claims.getSubject()).isEqualTo(userId.toString());
        assertThat(claims.getExpiration().toInstant()).isEqualTo(NOW.plus(Duration.ofDays(7)));
    }

    @Test
    void tokenOfWrongTypeIsRejected() {
        String refresh = jwtService.generateRefreshToken(userId, "a@b.com", Role.PATIENT);
        String access = jwtService.generateAccessToken(userId, "a@b.com", Role.PATIENT);

        assertThatThrownBy(() -> jwtService.parseAccessToken(refresh)).isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> jwtService.parseRefreshToken(access)).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void expiredTokenIsRejected() {
        String token = jwtService.generateAccessToken(userId, "a@b.com", Role.PATIENT);
        JwtService later = new JwtService(properties(SECRET), Clock.fixed(NOW.plus(Duration.ofMinutes(16)), ZoneOffset.UTC));

        assertThatThrownBy(() -> later.parseAccessToken(token))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void tokenSignedWithDifferentKeyIsRejected() {
        String otherSecret = Base64.getEncoder()
                .encodeToString("another-secret-used-by-an-attacker-with-enough-length!!".getBytes());
        String forged = new JwtService(properties(otherSecret), Clock.fixed(NOW, ZoneOffset.UTC))
                .generateAccessToken(userId, "a@b.com", Role.ADMIN);

        assertThatThrownBy(() -> jwtService.parseAccessToken(forged)).isInstanceOf(InvalidTokenException.class);
        assertThatThrownBy(() -> jwtService.parseAccessToken("not-a-jwt")).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void tooShortSecretFailsFast() {
        String shortSecret = Base64.getEncoder().encodeToString("short".getBytes());
        assertThatThrownBy(() -> new JwtService(properties(shortSecret), Clock.systemUTC()))
                .isInstanceOf(IllegalStateException.class);
    }

    static AppProperties properties(String secret) {
        return new AppProperties(new AppProperties.Jwt(secret, 15, 7), null, null, null, "UTC");
    }
}
