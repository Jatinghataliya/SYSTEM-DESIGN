package com.example.otp.controller;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateChallengeRequest(
        @NotBlank @Size(max = 150) String userReference,
        @NotNull ChallengePurpose purpose,
        @NotNull DeliveryChannel channel,
        @NotBlank @Size(max = 320) String destination) {

    @Override
    public String toString() {
        return "CreateChallengeRequest[redacted]";
    }
}
