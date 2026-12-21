package com.example.delivery.services;

import com.example.otp.contracts.OtpDeliveryOutboxEvent;

public interface DeliveryPayloadDecryptor {

    byte[] decrypt(OtpDeliveryOutboxEvent event);
}
