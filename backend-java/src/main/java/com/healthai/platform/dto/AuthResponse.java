package com.healthai.platform.dto;



/**
 * Token pair returned by login/register/refresh; {@code expiresIn} is the access-token lifetime in seconds.
 */
public record AuthResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        UserDto user){

    public static AuthResponse bearer(String accessToken, String refreshToken, long expiresIn, UserDto user) {
        return new AuthResponse(accessToken, refreshToken, "Bearer", expiresIn, user);
    }
}
