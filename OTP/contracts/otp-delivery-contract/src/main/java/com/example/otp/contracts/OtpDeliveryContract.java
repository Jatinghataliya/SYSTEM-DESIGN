package com.example.otp.contracts;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class OtpDeliveryContract {

    public static final String EVENT_TYPE = "OtpDeliveryRequested";
    public static final int SCHEMA_VERSION = 1;
    private static final String AAD_DOMAIN = "otp-delivery-payload-v1";

    private OtpDeliveryContract() {
    }

    public static byte[] associatedData(
            UUID tenantId,
            UUID challengeId,
            UUID eventId,
            String channel,
            int schemaVersion,
            String keyReference,
            String encryptionAlgorithm) {
        byte[] domain = AAD_DOMAIN.getBytes(StandardCharsets.UTF_8);
        byte[] eventType = EVENT_TYPE.getBytes(StandardCharsets.UTF_8);
        byte[] channelBytes = channel.getBytes(StandardCharsets.UTF_8);
        byte[] keyReferenceBytes = keyReference.getBytes(StandardCharsets.UTF_8);
        byte[] algorithmBytes = encryptionAlgorithm.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buffer = ByteBuffer.allocate(
                16 * 3 + Integer.BYTES * 6 + domain.length + eventType.length
                        + channelBytes.length + keyReferenceBytes.length + algorithmBytes.length);
        buffer.putInt(domain.length);
        buffer.put(domain);
        buffer.putInt(eventType.length);
        buffer.put(eventType);
        buffer.putLong(tenantId.getMostSignificantBits());
        buffer.putLong(tenantId.getLeastSignificantBits());
        buffer.putLong(challengeId.getMostSignificantBits());
        buffer.putLong(challengeId.getLeastSignificantBits());
        buffer.putLong(eventId.getMostSignificantBits());
        buffer.putLong(eventId.getLeastSignificantBits());
        buffer.putInt(schemaVersion);
        putBytes(buffer, channelBytes);
        putBytes(buffer, keyReferenceBytes);
        putBytes(buffer, algorithmBytes);
        return buffer.array();
    }

    private static void putBytes(ByteBuffer buffer, byte[] bytes) {
        buffer.putInt(bytes.length);
        buffer.put(bytes);
    }
}
