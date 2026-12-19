package com.ecom.user.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.ApiException;
import com.ecom.user.account.User;
import com.ecom.user.account.UserRepository;
import com.ecom.user.auth.AuthDtos.TokenResponse;
import com.ecom.user.config.AuthProperties;
import com.ecom.user.config.AuthProperties.ServiceClient;
import com.ecom.user.token.TokenService;
import com.ecom.user.token.TokenService.IssuedToken;

/** Verifies credentials and issues tokens for people (login) and for other services (client credentials). */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;
    private final AuthProperties properties;
    /**
     * Checked when the email is unknown, so "unknown email" and "wrong password" take about the same time
     * and an attacker cannot use response times to discover which emails are registered.
     */
    private final String dummyPasswordHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, TokenService tokenService,
            AuthProperties properties) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokenService = tokenService;
        this.properties = properties;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional(readOnly = true)
    public TokenResponse login(String email, String rawPassword) {
        Optional<User> found = users.findByEmail(email.trim().toLowerCase(Locale.ROOT));
        if (found.isEmpty()) {
            passwordEncoder.matches(rawPassword, dummyPasswordHash);
            throw new AuthFailedException("INVALID_CREDENTIALS", "Invalid email or password.");
        }
        User user = found.get();
        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw new AuthFailedException("INVALID_CREDENTIALS", "Invalid email or password.");
        }
        if (!user.isEnabled()) {
            throw new AuthFailedException("ACCOUNT_DISABLED", "This account is disabled.");
        }
        IssuedToken token = tokenService.issueUserToken(user.getId(), user.roleNames());
        log.info("User {} logged in", user.getId());
        return TokenResponse.bearer(token.value(), token.ttl().toSeconds());
    }

    public TokenResponse serviceToken(String clientId, String clientSecret) {
        ServiceClient client = properties.serviceClients().stream()
                .filter(candidate -> candidate.clientId().equals(clientId))
                .findFirst()
                .orElse(null);
        // Constant-time comparison: the time taken does not reveal how much of the secret matched.
        if (client == null || !MessageDigest.isEqual(
                client.clientSecret().getBytes(StandardCharsets.UTF_8),
                clientSecret.getBytes(StandardCharsets.UTF_8))) {
            log.warn("Rejected service-token request for client '{}'", clientId);
            throw new AuthFailedException("INVALID_CLIENT", "Invalid client credentials.");
        }
        IssuedToken token = tokenService.issueServiceToken(client.clientId());
        return TokenResponse.bearer(token.value(), token.ttl().toSeconds());
    }

    static class AuthFailedException extends ApiException {
        AuthFailedException(String code, String message) {
            super(HttpStatus.UNAUTHORIZED, code, message);
        }
    }
}
