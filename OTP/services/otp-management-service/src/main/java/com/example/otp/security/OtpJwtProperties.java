package com.example.otp.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "otp.jwt")
public record OtpJwtProperties(String issuerUri, String jwkSetUri, String audience) {
}
