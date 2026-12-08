package com.healthai.platform.service;

import com.healthai.platform.audit.AuditAction;
import com.healthai.platform.audit.AuditService;
import com.healthai.platform.domain.entity.PatientProfile;
import com.healthai.platform.domain.entity.RefreshToken;
import com.healthai.platform.domain.entity.User;
import com.healthai.platform.domain.enums.Role;
import com.healthai.platform.dto.AuthResponse;
import com.healthai.platform.dto.LoginRequest;
import com.healthai.platform.dto.RegisterRequest;
import com.healthai.platform.exception.ConflictException;
import com.healthai.platform.exception.InvalidTokenException;
import com.healthai.platform.mapper.UserMapper;
import com.healthai.platform.repository.PatientProfileRepository;
import com.healthai.platform.repository.RefreshTokenRepository;
import com.healthai.platform.repository.UserRepository;
import com.healthai.platform.security.JwtService;
import com.healthai.platform.security.UserPrincipal;
import com.healthai.platform.service.impl.AuthServiceImpl;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for registration, login auditing, refresh-token rotation and reuse detection in AuthServiceImpl.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2025-03-10T10:00:00Z");

    @Mock private UserRepository userRepository;
    @Mock private PatientProfileRepository patientProfileRepository;
    @Mock private RefreshTokenRepository refreshTokenRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AuthenticationManager authenticationManager;
    @Mock private JwtService jwtService;
    @Mock private AuditService auditService;

    private AuthServiceImpl authService;
    private User user;

    @BeforeEach
    void setUp() {
        authService = new AuthServiceImpl(userRepository, patientProfileRepository, refreshTokenRepository,
                passwordEncoder, authenticationManager, jwtService, new UserMapper(), auditService,
                Clock.fixed(NOW, ZoneOffset.UTC));
        user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("demo@healthai.com");
        user.setFullName("Alex Morgan");
        user.setRole(Role.PATIENT);
        user.setPasswordHash("$2a$10$hash");
        user.setEnabled(true);
    }

    private void stubTokenIssuing() {
        when(jwtService.generateAccessToken(any(), anyString(), any())).thenReturn("access-token");
        when(jwtService.generateRefreshToken(any(), anyString(), any())).thenReturn("refresh-token");
        when(jwtService.getRefreshTtl()).thenReturn(Duration.ofDays(7));
        when(jwtService.getAccessTtlSeconds()).thenReturn(900L);
    }

    @Test
    void registerRejectsDuplicateEmailCaseInsensitively() {
        when(userRepository.existsByEmailIgnoreCase("demo@healthai.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(new RegisterRequest("Alex", "  DEMO@healthai.com ", "Password@123")))
                .isInstanceOf(ConflictException.class);
        verify(userRepository, never()).saveAndFlush(any());
    }

    @Test
    void registerCreatesPatientWithHashedPasswordProfileAndHashedRefreshToken() {
        when(userRepository.existsByEmailIgnoreCase("new@healthai.com")).thenReturn(false);
        when(passwordEncoder.encode("Password@123")).thenReturn("$2a$10$encoded");
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(UUID.randomUUID());
            return u;
        });
        stubTokenIssuing();

        AuthResponse response = authService.register(new RegisterRequest("New User", "New@HealthAI.com", "Password@123"));

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).saveAndFlush(userCaptor.capture());
        assertThat(userCaptor.getValue().getEmail()).isEqualTo("new@healthai.com");
        assertThat(userCaptor.getValue().getRole()).isEqualTo(Role.PATIENT);
        assertThat(userCaptor.getValue().getPasswordHash()).isEqualTo("$2a$10$encoded");
        verify(patientProfileRepository).save(any(PatientProfile.class));

        ArgumentCaptor<RefreshToken> tokenCaptor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(tokenCaptor.capture());
        assertThat(tokenCaptor.getValue().getTokenHash()).hasSize(64).isNotEqualTo("refresh-token");
        assertThat(tokenCaptor.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.accessToken()).isEqualTo("access-token");
        assertThat(response.refreshToken()).isEqualTo("refresh-token");
        assertThat(response.expiresIn()).isEqualTo(900L);
        assertThat(response.user().email()).isEqualTo("new@healthai.com");
        verify(auditService).log(any(), eq(AuditAction.USER_REGISTERED), eq("user"), any());
    }

    @Test
    void loginFailureIsAuditedAndPropagated() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> authService.login(new LoginRequest("demo@healthai.com", "wrong")))
                .isInstanceOf(BadCredentialsException.class);
        verify(auditService).log(isNull(), eq(AuditAction.LOGIN_FAILED), eq("user"), isNull(), anyMap());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void loginSuccessUpdatesLastLoginAndReturnsTokens() {
        UserPrincipal principal = UserPrincipal.from(user);
        when(authenticationManager.authenticate(any()))
                .thenReturn(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        stubTokenIssuing();

        AuthResponse response = authService.login(new LoginRequest("demo@healthai.com", "Password@123"));

        assertThat(response.user().id()).isEqualTo(user.getId());
        assertThat(user.getLastLoginAt()).isEqualTo(NOW);
        verify(auditService).log(user.getId(), AuditAction.LOGIN_SUCCESS, "user", user.getId());
    }

    @Test
    void refreshRotatesTokenAndRevokesThePresentedOne() {
        RefreshToken stored = storedToken(false, NOW.plus(Duration.ofDays(3)));
        when(jwtService.parseRefreshToken("old-refresh")).thenReturn(claims());
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.of(stored));
        stubTokenIssuing();

        AuthResponse response = authService.refresh("old-refresh");

        assertThat(stored.isRevoked()).isTrue();
        assertThat(stored.getRevokedAt()).isEqualTo(NOW);
        assertThat(response.refreshToken()).isEqualTo("refresh-token");
        verify(refreshTokenRepository).save(any(RefreshToken.class));
    }

    @Test
    void reusingRevokedRefreshTokenRevokesAllSessions() {
        RefreshToken stored = storedToken(true, NOW.plus(Duration.ofDays(3)));
        when(jwtService.parseRefreshToken("stolen")).thenReturn(claims());
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> authService.refresh("stolen")).isInstanceOf(InvalidTokenException.class);
        verify(refreshTokenRepository).revokeAllForUser(user.getId(), NOW);
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void unknownRefreshTokenIsRejected() {
        when(jwtService.parseRefreshToken("unknown")).thenReturn(claims());
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refresh("unknown")).isInstanceOf(InvalidTokenException.class);
    }

    @Test
    void logoutRevokesStoredToken() {
        RefreshToken stored = storedToken(false, NOW.plus(Duration.ofDays(3)));
        when(refreshTokenRepository.findByTokenHash(anyString())).thenReturn(Optional.of(stored));

        authService.logout("some-refresh");

        assertThat(stored.isRevoked()).isTrue();
        verify(auditService).log(user.getId(), AuditAction.LOGOUT, "user", user.getId());
    }

    private RefreshToken storedToken(boolean revoked, Instant expiresAt) {
        RefreshToken token = new RefreshToken();
        token.setUser(user);
        token.setTokenHash("hash");
        token.setRevoked(revoked);
        token.setExpiresAt(expiresAt);
        return token;
    }

    private static Claims claims() {
        return Jwts.claims().subject(UUID.randomUUID().toString()).id("jti").build();
    }
}
