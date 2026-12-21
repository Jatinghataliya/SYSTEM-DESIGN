package com.example.otp.services;

import org.junit.jupiter.api.Test;

import java.security.SecureRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OtpCodeGeneratorTest {

    @Test
    void generatePreservesLeadingZeroes() {
        SecureRandom predictableRandom = new SecureRandom() {
            @Override
            public int nextInt(int bound) {
                return 7;
            }
        };

        OtpCodeGenerator generator = new OtpCodeGenerator(predictableRandom);

        assertEquals("000007", generator.generate());
    }

    @Test
    void generateAlwaysReturnsSixDigits() {
        OtpCodeGenerator generator = new OtpCodeGenerator();

        for (int attempt = 0; attempt < 100; attempt++) {
            assertTrue(generator.generate().matches("[0-9]{6}"));
        }
    }
}
