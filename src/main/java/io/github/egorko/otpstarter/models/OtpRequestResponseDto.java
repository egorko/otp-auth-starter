package io.github.egorko.otpstarter.models;

import java.time.Instant;

/**
 * DTO ответа на запрос генерации OTP кода.
 *
 * @param requestId идентификатор запроса
 * @param retryAfterSec время в секундах до возможности повторной отправки
 * @param retryAfterTime время в формате {@link Instant} до возможности повторной отправки
 * @param errorMessage сообщение об ошибке, если запрос не удался
 * @param devDebugCode код подтверждения (только для режима разработки)
 */
public record OtpRequestResponseDto(
        String requestId,
        int retryAfterSec,
        Instant retryAfterTime,
        String errorMessage,
        String devDebugCode) {

    /**
     * Создает объект ответа с сообщением об ошибке.
     *
     * @param errorMessage текст ошибки
     * @return объект {@link OtpRequestResponseDto} с ошибкой
     */
    public static OtpRequestResponseDto sendError(String errorMessage) {
        return new OtpRequestResponseDto(null, 0, null, errorMessage, null);
    }
}
