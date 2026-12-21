package com.example.otp.services;

import com.example.otp.repositories.ChallengeRepository;
import com.example.otp.repositories.IdempotencyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChallengePersistenceService {

    private final IdempotencyRepository idempotencyRepository;
    private final ChallengeRepository challengeRepository;

    public ChallengePersistenceService(
            IdempotencyRepository idempotencyRepository,
            ChallengeRepository challengeRepository) {
        this.idempotencyRepository = idempotencyRepository;
        this.challengeRepository = challengeRepository;
    }

    @Transactional
    public CreateChallengeResult persist(PersistChallengeCommand command) {
        var existing = idempotencyRepository.lockOrCreate(
                command.tenantId(), command.idempotencyKey(), command.requestHash());
        if (existing.isPresent()) {
            return existing.get();
        }

        challengeRepository.createChallengeAndOutbox(
                command.challengeId(),
                command.eventId(),
                command.tenantId(),
                command.scopeHash(),
                command.purpose(),
                command.channel(),
                command.destinationHash(),
                command.otpMac(),
                command.hmacKeyId(),
                command.policy(),
                command.expiresAt(),
                command.encryptedPayload());
        idempotencyRepository.complete(
                command.tenantId(), command.idempotencyKey(), command.challengeId());
        return new CreateChallengeResult(command.challengeId(), command.expiresAt());
    }
}
