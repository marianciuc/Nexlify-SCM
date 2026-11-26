package com.marianciuc.nexifly.users.auth;

import com.fasterxml.jackson.annotation.JsonProperty;

/** {@code types/api.ts:TokenPair} (snake_case) plus the {@code user} object the frontend reads (map §1.6). */
public record TokenResponse(
        @JsonProperty("access_token") String accessToken,
        @JsonProperty("refresh_token") String refreshToken,
        @JsonProperty("expires_in") long expiresIn,
        @JsonProperty("token_type") String tokenType,
        AuthUser user) {
}
