package com.example.otp.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "otp.security")
public record OtpSecurityProperties(
        String hmacKeyId,
        String hmacKeyBase64,
        String scopeKeyBase64,
        String localKekBase64,
        String localEncryptionKeyId) {
}
