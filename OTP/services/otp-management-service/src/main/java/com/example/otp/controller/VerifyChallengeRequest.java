package com.example.otp.controller;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record VerifyChallengeRequest(
        @NotBlank @Size(min = 6, max = 6) @Pattern(regexp = "[0-9]{6}") String code) {

    @Override
    public String toString() {
        return "VerifyChallengeRequest[redacted]";
    }
}
