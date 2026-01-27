package io.github.egorko.otpstarter.models;

/**
 * DTO для запроса генерации OTP кода.
 *
 * @param msisdn номер телефона пользователя
 */
public record OtpRequestDto(String msisdn) {}
