package com.ecom.user.token;

import java.io.IOException;
import java.io.InputStream;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import com.ecom.user.config.AuthProperties;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;

/**
 * The RSA key pair used to sign tokens.
 * <ul>
 *   <li>The private key never leaves this service.</li>
 *   <li>The public key is published as a JWKS document so other services can verify tokens without sharing
 *       any secret.</li>
 *   <li>The key id ({@code kid}) is the key's thumbprint, so verifiers can pick the right key after rotation.</li>
 * </ul>
 */
@Component
public class JwtKeys {

    private static final Logger log = LoggerFactory.getLogger(JwtKeys.class);

    private final RSAKey signingKey;

    public JwtKeys(AuthProperties properties, ResourceLoader resourceLoader) {
        KeyPair keyPair = StringUtils.hasText(properties.privateKeyLocation())
                ? loadKeyPair(properties, resourceLoader)
                : generateEphemeralKeyPair();
        try {
            this.signingKey = new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                    .privateKey((RSAPrivateKey) keyPair.getPrivate())
                    .keyIDFromThumbprint()
                    .build();
        } catch (JOSEException e) {
            throw new IllegalStateException("Could not build the JWT signing key", e);
        }
    }

    /** Public and private key, used by the token encoder. */
    public RSAKey signingKey() {
        return signingKey;
    }

    public RSAPublicKey publicKey() {
        try {
            return signingKey.toRSAPublicKey();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The JWKS document: public key material only. */
    public Map<String, Object> publicJwkSet() {
        return new JWKSet(signingKey.toPublicJWK()).toJSONObject();
    }

    private static KeyPair loadKeyPair(AuthProperties properties, ResourceLoader resourceLoader) {
        if (!StringUtils.hasText(properties.publicKeyLocation())) {
            throw new IllegalStateException("auth.public-key-location is required when auth.private-key-location is set");
        }
        try (InputStream privateIn = resourceLoader.getResource(properties.privateKeyLocation()).getInputStream();
             InputStream publicIn = resourceLoader.getResource(properties.publicKeyLocation()).getInputStream()) {
            RSAPrivateKey privateKey = RsaKeyConverters.pkcs8().convert(privateIn);
            RSAPublicKey publicKey = RsaKeyConverters.x509().convert(publicIn);
            log.info("Loaded JWT signing key from configured PEM files");
            return new KeyPair(publicKey, privateKey);
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the configured JWT key files", e);
        }
    }

    private static KeyPair generateEphemeralKeyPair() {
        log.warn("No JWT key configured: generated a temporary signing key. Tokens become invalid when this "
                + "service restarts. Set JWT_PRIVATE_KEY_LOCATION / JWT_PUBLIC_KEY_LOCATION outside development.");
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
