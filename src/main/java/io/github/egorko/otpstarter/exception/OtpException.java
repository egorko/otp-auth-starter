package io.github.egorko.otpstarter.exception;

import io.github.egorko.otpstarter.service.OtpService;
import lombok.Getter;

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
     * Конструктор исключения.
     *
     * @param message сообщение об ошибке
     * @param error тип ошибки при запросе OTP
     */
    public OtpException(String message, OtpService.RequestError error) {
        super(message);
        this.error = error;
    }
}
