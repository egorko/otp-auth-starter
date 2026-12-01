package io.github.egorko.otpstarter.exception;

/**
 * При проверке кода не передан {@code requestId}, хотя {@code otp.request-id-required=true}.
 */
public class RequestIdRequiredException extends IllegalArgumentException {

    /**
     * Создаёт исключение со стандартным сообщением {@code requestId is required}.
     */
    public RequestIdRequiredException() {
        super("requestId is required");
    }

    /**
     * Создаёт исключение с заданным сообщением.
     *
     * @param message сообщение об ошибке
     */
    public RequestIdRequiredException(String message) {
        super(message);
    }
}
