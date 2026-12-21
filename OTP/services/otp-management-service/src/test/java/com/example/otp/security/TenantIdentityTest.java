package com.example.otp.security;

import com.example.otp.services.exception.TenantIdentityException;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TenantIdentityTest {

    private final TenantIdentity tenantIdentity = new TenantIdentity();

    @Test
    void derivesTenantFromValidatedJwtClaim() {
        UUID tenantId = UUID.randomUUID();
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .claim("tenant_id", tenantId.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        assertEquals(tenantId, tenantIdentity.tenantId(jwt));
    }

    @Test
    void rejectsMissingOrInvalidTenantClaim() {
        Jwt missingClaim = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        Jwt malformedClaim = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .claim("tenant_id", "not-a-uuid")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();

        assertThrows(TenantIdentityException.class, () -> tenantIdentity.tenantId(missingClaim));
        assertThrows(TenantIdentityException.class, () -> tenantIdentity.tenantId(malformedClaim));
    }
}
