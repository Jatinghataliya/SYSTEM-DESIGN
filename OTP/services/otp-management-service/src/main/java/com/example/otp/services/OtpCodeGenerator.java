package com.example.otp.services;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Objects;

public final class OtpCodeGenerator {

    private static final int OTP_SPACE = 1_000_000;
    private static final int OTP_LENGTH = 6;

    private final SecureRandom secureRandom;

    public OtpCodeGenerator() {
        this(new SecureRandom());
    }

    OtpCodeGenerator(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
    }

    public String generate() {
        return String.format(Locale.ROOT, "%0" + OTP_LENGTH + "d", secureRandom.nextInt(OTP_SPACE));
    }
}
