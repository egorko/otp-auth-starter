package io.github.egorko.otpstarter.models;

/**
 * DTO для запроса проверки OTP кода.
 *
 * @param msisdn номер телефона пользователя
 * @param requestId идентификатор запроса (необязательно, если настроено в свойствах)
 * @param code введенный пользователем код
 */
public record OtpVerifyRequestDto(String msisdn, String requestId, String code) {}
