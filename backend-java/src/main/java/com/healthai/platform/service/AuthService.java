package com.healthai.platform.service;

import com.healthai.platform.dto.AuthResponse;
import com.healthai.platform.dto.LoginRequest;
import com.healthai.platform.dto.RegisterRequest;

/**
 * Account registration and token lifecycle: login, refresh-token rotation and logout (revocation).
 */
public interface AuthService {

    AuthResponse register(RegisterRequest request);

    AuthResponse login(LoginRequest request);

    AuthResponse refresh(String refreshToken);

    void logout(String refreshToken);
}
