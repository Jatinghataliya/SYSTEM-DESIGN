package com.example.otp.services;

import com.example.otp.repositories.ChallengeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class VerificationPersistenceService {

    private final ChallengeRepository challengeRepository;

    public VerificationPersistenceService(ChallengeRepository challengeRepository) {
        this.challengeRepository = challengeRepository;
    }

    @Transactional
    public VerificationResult verify(UUID tenantId, UUID challengeId, boolean codeMatches) {
        return challengeRepository.verifyLocked(tenantId, challengeId, codeMatches);
    }
}
