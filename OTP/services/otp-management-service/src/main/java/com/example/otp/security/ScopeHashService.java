package com.example.otp.security;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class ScopeHashService {

    private static final String ALGORITHM = "HmacSHA256";
    private final SecretKey key;

    public ScopeHashService(SecretKey key) {
        this.key = Objects.requireNonNull(key, "key");
    }

    public byte[] challengeScope(
            UUID tenantId,
            String userReference,
            ChallengePurpose purpose,
            DeliveryChannel channel) {
        return calculate("challenge-scope-v1", List.of(
                tenantId.toString(), userReference, purpose.name(), channel.name()));
    }

    public byte[] requestFingerprint(
            UUID tenantId,
            String userReference,
            ChallengePurpose purpose,
            DeliveryChannel channel,
            String normalizedDestination) {
        return calculate("create-challenge-request-v1", List.of(
                tenantId.toString(), userReference, purpose.name(), channel.name(), normalizedDestination));
    }

    public byte[] destinationHash(String normalizedDestination) {
        return calculate("destination-reference-v1", List.of(normalizedDestination));
    }

    public String redisKey(byte[] scopeHash) {
        return "otp:rate:" + HexFormat.of().formatHex(scopeHash);
    }

    private byte[] calculate(String domain, List<String> fields) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            updateField(mac, domain);
            for (String field : fields) {
                updateField(mac, field);
            }
            return mac.doFinal();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Unable to calculate keyed identifier", exception);
        }
    }

    private static void updateField(Mac mac, String value) {
        byte[] bytes = Objects.requireNonNull(value, "value").getBytes(StandardCharsets.UTF_8);
        mac.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
        mac.update(bytes);
    }
}
