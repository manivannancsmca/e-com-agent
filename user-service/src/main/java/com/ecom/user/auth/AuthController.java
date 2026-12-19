package com.ecom.user.auth;

import java.util.Map;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.user.account.AccountService;
import com.ecom.user.account.UserDtos.UserResponse;
import com.ecom.user.auth.AuthDtos.LoginRequest;
import com.ecom.user.auth.AuthDtos.RegisterRequest;
import com.ecom.user.auth.AuthDtos.ServiceTokenRequest;
import com.ecom.user.auth.AuthDtos.TokenResponse;
import com.ecom.user.token.JwtKeys;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AccountService accountService;
    private final AuthService authService;
    private final JwtKeys jwtKeys;

    public AuthController(AccountService accountService, AuthService authService, JwtKeys jwtKeys) {
        this.accountService = accountService;
        this.authService = authService;
        this.jwtKeys = jwtKeys;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return accountService.registerCustomer(request.email(), request.password(), request.fullName());
    }

    @PostMapping("/login")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request.email(), request.password());
    }

    /** Internal: other services exchange their client credentials for a SERVICE token. Blocked at the gateway. */
    @PostMapping("/service-token")
    public TokenResponse serviceToken(@Valid @RequestBody ServiceTokenRequest request) {
        return authService.serviceToken(request.clientId(), request.clientSecret());
    }

    /** Public signing key(s) in JWKS format, used by every other service to verify our tokens. */
    @GetMapping("/.well-known/jwks.json")
    public Map<String, Object> jwks() {
        return jwtKeys.publicJwkSet();
    }
}
