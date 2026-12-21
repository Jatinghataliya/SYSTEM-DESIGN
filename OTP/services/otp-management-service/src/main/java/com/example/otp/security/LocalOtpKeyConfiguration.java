package com.example.otp.security;

import com.example.otp.services.OtpHmacService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

@Configuration
@Profile({"local", "test", "vault"})
public class LocalOtpKeyConfiguration {

    @Bean
    OtpHmacKeyProvider otpHmacKeyProvider(OtpSecurityProperties properties) {
        SecretKey key = configuredKey(properties.hmacKeyBase64(), "otp.security.hmac-key-base64");
        String keyId = properties.hmacKeyId();
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException("otp.security.hmac-key-id must not be blank");
        }
        return new OtpHmacKeyProvider() {
            @Override
            public ActiveKey getActiveKey() {
                return new ActiveKey(keyId, key);
            }

            @Override
            public SecretKey getKey(String requestedKeyId) {
                return keyId.equals(requestedKeyId) ? key : null;
            }
        };
    }

    @Bean
    ScopeHashService scopeHashService(OtpSecurityProperties properties) {
        return new ScopeHashService(configuredKey(
                properties.scopeKeyBase64(), "otp.security.scope-key-base64"));
    }

    @Bean
    OtpHmacService otpHmacService(OtpHmacKeyProvider keyProvider) {
        return new OtpHmacService(keyProvider);
    }

    private static SecretKey configuredKey(String encodedKey, String propertyName) {
        if (encodedKey == null || encodedKey.isBlank()) {
            throw new IllegalStateException("Required key property is not configured: " + propertyName);
        }
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(encodedKey);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(propertyName + " must be valid Base64", exception);
        }
        if (keyBytes.length != 32) {
            throw new IllegalStateException(propertyName + " must decode to exactly 32 bytes");
        }
        return new SecretKeySpec(keyBytes, "HmacSHA256");
    }
}
