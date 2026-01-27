package io.github.egorko.otpstarter.service;

/**
 * Интерфейс для отправки SMS сообщений с кодом подтверждения.
 */
public interface SmsSender {
    /**
     * Отправить SMS сообщение.
     *
     * @param msisdn номер телефона получателя
     * @param smsText текст сообщения (обычно содержит код)
     */
    void sendSms(String msisdn, String smsText);
}
