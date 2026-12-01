package io.github.egorko.otpstarter.exception;

/**
 * Номер телефона не прошёл валидацию (пустой или не соответствует маске {@code otp.phone-mask}).
 */
public class InvalidMsisdnException extends IllegalArgumentException {

    /**
     * Создаёт исключение.
     *
     * @param message сообщение об ошибке
     */
    public InvalidMsisdnException(String message) {
        super(message);
    }
}
