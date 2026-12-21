package com.example.otp.services;

import com.example.otp.domain.ChallengePurpose;
import com.example.otp.security.OtpHmacKeyProvider;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OtpHmacServiceTest {

    private static final String KEY_ID = "test-key-v1";
    private static final SecretKey KEY = new SecretKeySpec(
            "test-only-hmac-key-material-32-bytes".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

    private final OtpHmacService service = new OtpHmacService(new OtpHmacKeyProvider() {
        @Override
        public ActiveKey getActiveKey() {
            return new ActiveKey(KEY_ID, KEY);
        }

        @Override
        public SecretKey getKey(String keyId) {
            return KEY_ID.equals(keyId) ? KEY : null;
        }
    });

    @Test
    void hashCanBeVerifiedForTheSameTenantChallengeAndPurpose() {
        UUID tenantId = UUID.randomUUID();
        UUID challengeId = UUID.randomUUID();
        OtpHmacService.HashedOtp hashedOtp = service.hash(
                tenantId, challengeId, ChallengePurpose.LOGIN, "001234");

        assertTrue(service.matches(KEY_ID, tenantId, challengeId,
                ChallengePurpose.LOGIN, "001234", hashedOtp.mac()));
    }

    @Test
    void hashDoesNotVerifyForDifferentContextOrCode() {
        UUID tenantId = UUID.randomUUID();
        UUID challengeId = UUID.randomUUID();
        byte[] hash = service.hash(tenantId, challengeId, ChallengePurpose.LOGIN, "001234").mac();

        assertFalse(service.matches(KEY_ID, UUID.randomUUID(), challengeId,
                ChallengePurpose.LOGIN, "001234", hash));
        assertFalse(service.matches(KEY_ID, tenantId, challengeId,
                ChallengePurpose.PASSWORD_RESET, "001234", hash));
        assertFalse(service.matches(KEY_ID, tenantId, challengeId,
                ChallengePurpose.LOGIN, "001235", hash));
    }

    @Test
    void rejectsMalformedOtp() {
        assertThrows(IllegalArgumentException.class,
                () -> service.hash(UUID.randomUUID(), UUID.randomUUID(),
                        ChallengePurpose.LOGIN, "12345"));
    }

    @Test
    void rejectsMalformedStoredMac() {
        assertThrows(IllegalArgumentException.class,
                () -> service.matches(KEY_ID, UUID.randomUUID(), UUID.randomUUID(),
                        ChallengePurpose.LOGIN, "123456", new byte[1]));
    }
}
