package com.healthai.platform.controller;

import com.healthai.platform.config.AppProperties;
import com.healthai.platform.domain.enums.Role;
import com.healthai.platform.dto.AuthResponse;
import com.healthai.platform.dto.LoginRequest;
import com.healthai.platform.dto.UserDto;
import com.healthai.platform.exception.ConflictException;
import com.healthai.platform.security.CustomUserDetailsService;
import com.healthai.platform.security.JwtAuthenticationFilter;
import com.healthai.platform.security.JwtService;
import com.healthai.platform.security.RestAuthenticationEntryPoint;
import com.healthai.platform.security.SecurityConfig;
import com.healthai.platform.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-layer slice test for AuthController with the real security configuration and ProblemDetail error handling.
 */
@WebMvcTest(AuthController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, RestAuthenticationEntryPoint.class, JwtAuthenticationFilter.class})
@EnableConfigurationProperties(AppProperties.class)
class AuthControllerTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private AuthService authService;
    @MockBean private JwtService jwtService;
    @MockBean private CustomUserDetailsService userDetailsService;

    private static AuthResponse sampleResponse() {
        UserDto user = new UserDto(UUID.randomUUID(), "demo@healthai.com", "Alex Morgan", Role.PATIENT,
                null, null, null, Instant.parse("2025-01-01T00:00:00Z"));
        return AuthResponse.bearer("access", "refresh", 900, user);
    }

    @Test
    void loginReturnsTokenPair() throws Exception {
        when(authService.login(any(LoginRequest.class))).thenReturn(sampleResponse());

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"demo@healthai.com\",\"password\":\"Password@123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access"))
                .andExpect(jsonPath("$.refreshToken").value("refresh"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.user.email").value("demo@healthai.com"))
                .andExpect(jsonPath("$.user.role").value("PATIENT"))
                .andExpect(header().string("X-Frame-Options", "DENY"));
    }

    @Test
    void invalidCredentialsReturn401ProblemDetail() throws Exception {
        when(authService.login(any(LoginRequest.class))).thenThrow(new BadCredentialsException("bad"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"demo@healthai.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.detail").value("Invalid email or password"))
                .andExpect(jsonPath("$.instance").value("/api/v1/auth/login"));
    }

    @Test
    void registerValidatesPayload() throws Exception {
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"\",\"email\":\"not-an-email\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists())
                .andExpect(jsonPath("$.errors.fullName").exists());
    }

    @Test
    void registerReturns201() throws Exception {
        when(authService.register(any())).thenReturn(sampleResponse());

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Alex Morgan\",\"email\":\"demo@healthai.com\",\"password\":\"Password@123\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.fullName").value("Alex Morgan"));
    }

    @Test
    void duplicateRegistrationReturns409() throws Exception {
        when(authService.register(any())).thenThrow(new ConflictException("An account with this email already exists"));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"Alex Morgan\",\"email\":\"demo@healthai.com\",\"password\":\"Password@123\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Conflict"));
    }

    @Test
    void logoutReturns204() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"abc\"}"))
                .andExpect(status().isNoContent());
        verify(authService).logout(eq("abc"));
    }
}
