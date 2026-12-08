package com.healthai.platform.service.impl;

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
import com.healthai.platform.service.AuthService;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Default {@link AuthService}. Refresh tokens are JWTs whose SHA-256 hash is persisted in {@code refresh_tokens};
 * every refresh revokes the presented token and issues a new pair (rotation). Presenting an already revoked token
 * is treated as token theft and revokes all of the user's sessions.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final UserRepository userRepository;
    private final PatientProfileRepository patientProfileRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final UserMapper userMapper;
    private final AuditService auditService;
    private final Clock clock;

    @Override
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ConflictException("An account with this email already exists");
        }
        User user = new User();
        user.setEmail(email);
        user.setFullName(request.fullName().trim());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(Role.PATIENT);
        user.setEnabled(true);
        user.setLastLoginAt(clock.instant());
        user = userRepository.saveAndFlush(user);

        PatientProfile profile = new PatientProfile();
        profile.setUser(user);
        patientProfileRepository.save(profile);

        auditService.log(user.getId(), AuditAction.USER_REGISTERED, "user", user.getId());
        return issueTokens(user);
    }

    @Override
    @Transactional
    public AuthResponse login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.password()));
        } catch (AuthenticationException ex) {
            auditService.log(null, AuditAction.LOGIN_FAILED, "user", null,
                    Map.of("email", email, "reason", ex.getClass().getSimpleName()));
            throw ex;
        }
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        User user = userRepository.findById(principal.id())
                .orElseThrow(() -> new InvalidTokenException("User no longer exists"));
        user.setLastLoginAt(clock.instant());
        auditService.log(user.getId(), AuditAction.LOGIN_SUCCESS, "user", user.getId());
        return issueTokens(user);
    }

    @Override
    @Transactional(noRollbackFor = InvalidTokenException.class)
    public AuthResponse refresh(String refreshToken) {
        Claims claims = jwtService.parseRefreshToken(refreshToken);
        RefreshToken stored = refreshTokenRepository.findByTokenHash(hash(refreshToken))
                .orElseThrow(() -> new InvalidTokenException("Refresh token is not recognised"));
        Instant now = clock.instant();
        if (stored.isRevoked()) {
            UUID userId = stored.getUser().getId();
            log.warn("Refresh token reuse detected for user {}", userId);
            refreshTokenRepository.revokeAllForUser(userId, now);
            auditService.log(userId, AuditAction.TOKEN_REUSE_DETECTED, "user", userId, Map.of("jti", String.valueOf(claims.getId())));
            throw new InvalidTokenException("Refresh token has been revoked");
        }
        if (!stored.isActive(now)) {
            throw new InvalidTokenException("Refresh token has expired");
        }
        User user = stored.getUser();
        if (!user.isEnabled()) {
            throw new InvalidTokenException("Account is disabled");
        }
        stored.setRevoked(true);
        stored.setRevokedAt(now);
        auditService.log(user.getId(), AuditAction.TOKEN_REFRESHED, "user", user.getId());
        return issueTokens(user);
    }

    @Override
    @Transactional
    public void logout(String refreshToken) {
        refreshTokenRepository.findByTokenHash(hash(refreshToken)).ifPresent(token -> {
            if (!token.isRevoked()) {
                token.setRevoked(true);
                token.setRevokedAt(clock.instant());
            }
            auditService.log(token.getUser().getId(), AuditAction.LOGOUT, "user", token.getUser().getId());
        });
    }

    private AuthResponse issueTokens(User user) {
        String accessToken = jwtService.generateAccessToken(user.getId(), user.getEmail(), user.getRole());
        String refreshToken = jwtService.generateRefreshToken(user.getId(), user.getEmail(), user.getRole());
        RefreshToken entity = new RefreshToken();
        entity.setUser(user);
        entity.setTokenHash(hash(refreshToken));
        entity.setExpiresAt(clock.instant().plus(jwtService.getRefreshTtl()));
        entity.setRevoked(false);
        refreshTokenRepository.save(entity);
        return AuthResponse.bearer(accessToken, refreshToken, jwtService.getAccessTtlSeconds(), userMapper.toDto(user));
    }

    static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
