package ru.sifox.common.auth.otp.otpstarter.models;

import java.time.Instant;

public record OtpRequestResponseDto(
        String requestId,
        int retryAfterSec,
        Instant retryAfterTime,
        String errorMessage,
        String devDebugCode) {
    public static OtpRequestResponseDto sendError(String errorMessage) {
        return new OtpRequestResponseDto(null, 0, null, errorMessage, null);
    }
}
