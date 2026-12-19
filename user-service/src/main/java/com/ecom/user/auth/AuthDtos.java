package com.ecom.user.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the authentication endpoints. */
public final class AuthDtos {

    private AuthDtos() {
    }

    /** BCrypt only uses the first 72 bytes of a password, so longer passwords are rejected rather than truncated. */
    public record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(min = 8, max = 72) String password,
            @NotBlank @Size(max = 120) String fullName) {

        @Override
        public String toString() {
            return "RegisterRequest[email=" + email + ", password=****]"; // never log passwords
        }
    }

    public record LoginRequest(@NotBlank String email, @NotBlank String password) {

        @Override
        public String toString() {
            return "LoginRequest[email=" + email + ", password=****]";
        }
    }

    public record ServiceTokenRequest(@NotBlank String clientId, @NotBlank String clientSecret) {

        @Override
        public String toString() {
            return "ServiceTokenRequest[clientId=" + clientId + ", clientSecret=****]";
        }
    }

    /** @param expiresIn seconds until the token expires */
    public record TokenResponse(String accessToken, String tokenType, long expiresIn) {

        public static TokenResponse bearer(String token, long expiresInSeconds) {
            return new TokenResponse(token, "Bearer", expiresInSeconds);
        }
    }
}
