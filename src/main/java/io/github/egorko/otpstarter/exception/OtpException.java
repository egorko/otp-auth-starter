package io.github.egorko.otpstarter.exception;

import io.github.egorko.otpstarter.service.OtpService;
import lombok.Getter;

import java.time.Instant;

/**
 * Исключение, выбрасываемое при ошибках в работе OTP сервиса.
 */
@Getter
public class OtpException extends RuntimeException {
    /**
     * Тип ошибки при запросе OTP.
     */
    private final OtpService.RequestError error;

    /**
     * Через сколько секунд (с округлением вверх) можно повторить запрос; {@code null}, если неизвестно.
     */
    private final Integer retryAfterSec;

    /**
     * Момент, начиная с которого запрос можно повторить; {@code null}, если неизвестен.
     */
    private final Instant retryAfterTime;

    /**
     * Конструктор исключения (без информации о времени повтора).
     *
     * @param message сообщение об ошибке
     * @param error тип ошибки при запросе OTP
     */
    public OtpException(String message, OtpService.RequestError error) {
        this(message, error, null, null);
    }

    /**
     * Конструктор исключения с информацией о времени повтора.
     *
     * @param message сообщение об ошибке
     * @param error тип ошибки при запросе OTP
     * @param retryAfterSec секунд до возможного повтора (округление вверх)
     * @param retryAfterTime момент возможного повтора
     */
    public OtpException(String message, OtpService.RequestError error, Integer retryAfterSec, Instant retryAfterTime) {
        super(message);
        this.error = error;
        this.retryAfterSec = retryAfterSec;
        this.retryAfterTime = retryAfterTime;
    }
}
