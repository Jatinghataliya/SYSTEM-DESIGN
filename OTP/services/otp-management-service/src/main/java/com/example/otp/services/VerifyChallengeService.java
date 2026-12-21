package com.example.otp.services;

import com.example.otp.repositories.ChallengeRepository;
import com.example.otp.services.exception.ChallengeNotFoundException;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class VerifyChallengeService {

    private static final Pattern OTP_PATTERN = Pattern.compile("[0-9]{6}");

    private final ChallengeRepository challengeRepository;
    private final OtpHmacService otpHmacService;
    private final VerificationPersistenceService verificationPersistenceService;

    public VerifyChallengeService(
            ChallengeRepository challengeRepository,
            OtpHmacService otpHmacService,
            VerificationPersistenceService verificationPersistenceService) {
        this.challengeRepository = challengeRepository;
        this.otpHmacService = otpHmacService;
        this.verificationPersistenceService = verificationPersistenceService;
    }

    public VerificationResult verify(UUID tenantId, UUID challengeId, String code) {
        if (code == null || !OTP_PATTERN.matcher(code).matches()) {
            throw new IllegalArgumentException("OTP must contain exactly six digits");
        }
        ChallengeRepository.OtpVerificationData verificationData = challengeRepository
                .findOtpVerificationData(tenantId, challengeId)
                .orElseThrow(ChallengeNotFoundException::new);
        boolean matches = otpHmacService.matches(
                verificationData.hmacKeyId(),
                tenantId,
                challengeId,
                verificationData.purpose(),
                code,
                verificationData.otpMac());
        return verificationPersistenceService.verify(tenantId, challengeId, matches);
    }
}
