package com.example.otp.controller;

import com.example.otp.security.TenantIdentity;
import com.example.otp.services.CreateChallengeCommand;
import com.example.otp.services.CreateChallengeResult;
import com.example.otp.services.CreateChallengeService;
import com.example.otp.services.VerificationResult;
import com.example.otp.services.VerifyChallengeService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/challenges")
public class ChallengeController {

    private final CreateChallengeService createChallengeService;
    private final VerifyChallengeService verifyChallengeService;
    private final TenantIdentity tenantIdentity;

    public ChallengeController(
            CreateChallengeService createChallengeService,
            VerifyChallengeService verifyChallengeService,
            TenantIdentity tenantIdentity) {
        this.createChallengeService = createChallengeService;
        this.verifyChallengeService = verifyChallengeService;
        this.tenantIdentity = tenantIdentity;
    }

    @PostMapping
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.CREATED)
    public CreateChallengeResponse create(
            @AuthenticationPrincipal Jwt jwt,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateChallengeRequest request) {
        UUID tenantId = tenantIdentity.tenantId(jwt);
        CreateChallengeResult result = createChallengeService.create(new CreateChallengeCommand(
                tenantId,
                idempotencyKey,
                request.userReference(),
                request.purpose(),
                request.channel(),
                request.destination()));
        return new CreateChallengeResponse(result.challengeId(), result.expiresAt());
    }

    @PostMapping("/{challengeId}/verify")
    public VerifyChallengeResponse verify(
            @AuthenticationPrincipal Jwt jwt,
            @org.springframework.web.bind.annotation.PathVariable UUID challengeId,
            @Valid @RequestBody VerifyChallengeRequest request) {
        UUID tenantId = tenantIdentity.tenantId(jwt);
        VerificationResult result = verifyChallengeService.verify(tenantId, challengeId, request.code());
        return new VerifyChallengeResponse(result.verified(), result.status(), result.attemptsRemaining());
    }
}
