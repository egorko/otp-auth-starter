package io.github.egorko.otpstarter.models;

import io.github.egorko.otpstarter.service.OtpService;

/**
 * DTO ответа на проверку OTP кода.
 *
 * @param success true, если код верный
 * @param reason причина результата
 * @param attemptsLeft сколько попыток ввода осталось (для WRONG_CODE и SUCCESS; иначе 0)
 */
public record OtpVerifyResponseDto(boolean success, OtpService.Reason reason, int attemptsLeft) {

    /**
     * Создает объект ответа из результата проверки.
     *
     * @param r результат {@link OtpService#verifyCode(String, String, String)}
     * @return объект {@link OtpVerifyResponseDto}
     */
    public static OtpVerifyResponseDto from(OtpService.VerifyResult r) {
        return new OtpVerifyResponseDto(r.success(), r.reason(), r.attemptsLeft());
    }
}
