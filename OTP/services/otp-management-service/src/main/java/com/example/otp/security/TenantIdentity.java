package com.example.otp.security;

import com.example.otp.services.exception.TenantIdentityException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class TenantIdentity {

    public UUID tenantId(Jwt jwt) {
        Object tenantClaim = jwt.getClaims().get("tenant_id");
        if (!(tenantClaim instanceof String tenantId)) {
            throw new TenantIdentityException();
        }
        try {
            return UUID.fromString(tenantId);
        } catch (IllegalArgumentException exception) {
            throw new TenantIdentityException();
        }
    }
}
