package io.github.egorko.otpstarter.models;

import io.github.egorko.otpstarter.exception.OtpException;
import io.github.egorko.otpstarter.service.OtpService;

import java.time.Instant;

/**
 * DTO ответа на запрос генерации OTP кода.
 *
 * @param requestId идентификатор запроса
 * @param retryAfterSec время в секундах до возможности повторной отправки
 * @param retryAfterTime время в формате {@link Instant} до возможности повторной отправки
 * @param errorMessage сообщение об ошибке, если запрос не удался
 * @param devDebugCode код подтверждения (только для режима разработки)
 * @param codeLength длина отправленного кода (0 - не задана)
 * @param ttlSec срок жизни кода в секундах (0 - не задан)
 * @param maxAttempts максимальное количество попыток ввода кода (0 - не задано)
 */
public record OtpRequestResponseDto(
        String requestId,
        int retryAfterSec,
        Instant retryAfterTime,
        String errorMessage,
        String devDebugCode,
        int codeLength,
        int ttlSec,
        int maxAttempts) {

    /**
     * Конструктор для совместимости со старым составом полей (параметры кода = 0).
     *
     * @param requestId идентификатор запроса
     * @param retryAfterSec время в секундах до возможности повторной отправки
     * @param retryAfterTime время до возможности повторной отправки
     * @param errorMessage сообщение об ошибке, если запрос не удался
     * @param devDebugCode код подтверждения (только для режима разработки)
     */
    public OtpRequestResponseDto(String requestId, int retryAfterSec, Instant retryAfterTime,
                                 String errorMessage, String devDebugCode) {
        this(requestId, retryAfterSec, retryAfterTime, errorMessage, devDebugCode, 0, 0, 0);
    }

    /**
     * Создает объект ответа с сообщением об ошибке.
     *
     * @param errorMessage текст ошибки
     * @return объект {@link OtpRequestResponseDto} с ошибкой
     */
    public static OtpRequestResponseDto sendError(String errorMessage) {
        return new OtpRequestResponseDto(null, 0, null, errorMessage, null);
    }

    /**
     * Создает объект ответа с ошибкой лимита; когда можно повторить, берётся из исключения.
     *
     * @param e исключение запроса кода
     * @return объект {@link OtpRequestResponseDto} с ошибкой и временем повтора
     */
    public static OtpRequestResponseDto sendError(OtpException e) {
        return new OtpRequestResponseDto(null,
                e.getRetryAfterSec() == null ? 0 : e.getRetryAfterSec(),
                e.getRetryAfterTime(), e.getMessage(), null);
    }

    /**
     * Создает объект ответа из результата запроса кода.
     *
     * @param r результат {@link OtpService#requestCode(String)}
     * @return объект {@link OtpRequestResponseDto}
     */
    public static OtpRequestResponseDto from(OtpService.RequestResult r) {
        return new OtpRequestResponseDto(r.requestId(), r.retryAfterSec(), r.retryAfterTime(), null,
                r.devDebugCode(), r.codeLength(), r.ttlSec(), r.maxAttempts());
    }
}
