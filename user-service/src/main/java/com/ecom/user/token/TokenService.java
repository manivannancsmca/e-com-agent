package com.ecom.user.token;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import com.ecom.common.security.CurrentUser;
import com.ecom.common.security.Roles;
import com.ecom.user.config.AuthProperties;

/**
 * Issues signed JWTs. Tokens carry only what other services need to authorise a request:
 * the subject (user id), the roles, and the standard issuer/audience/expiry claims. No email or name,
 * so a leaked token or log line exposes as little personal data as possible.
 */
@Service
public class TokenService {

    private final JwtEncoder encoder;
    private final JwtKeys keys;
    private final AuthProperties properties;
    private final Clock clock;

    public TokenService(JwtEncoder encoder, JwtKeys keys, AuthProperties properties, Clock clock) {
        this.encoder = encoder;
        this.keys = keys;
        this.properties = properties;
        this.clock = clock;
    }

    public IssuedToken issueUserToken(long userId, Collection<String> roles) {
        return issue(String.valueOf(userId), List.copyOf(roles), properties.accessTokenTtl());
    }

    public IssuedToken issueServiceToken(String clientId) {
        return issue(CurrentUser.SERVICE_SUBJECT_PREFIX + clientId, List.of(Roles.SERVICE),
                properties.serviceTokenTtl());
    }

    private IssuedToken issue(String subject, List<String> roles, Duration ttl) {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .issuer(properties.issuer())
                .audience(List.of(properties.audience()))
                .subject(subject)
                .issuedAt(now)
                .expiresAt(now.plus(ttl))
                .claim(Roles.CLAIM, roles)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
                .keyId(keys.signingKey().getKeyID())
                .build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(value, ttl);
    }

    public record IssuedToken(String value, Duration ttl) {
    }
}
