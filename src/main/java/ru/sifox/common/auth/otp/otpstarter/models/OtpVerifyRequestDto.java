package ru.sifox.common.auth.otp.otpstarter.models;

public record OtpVerifyRequestDto(String msisdn, String requestId, String code) {}
