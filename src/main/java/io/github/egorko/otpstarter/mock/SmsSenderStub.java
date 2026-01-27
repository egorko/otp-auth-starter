package io.github.egorko.otpstarter.mock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import io.github.egorko.otpstarter.service.SmsSender;

/**
 * Заглушка для {@link SmsSender}, которая просто логирует отправляемые коды.
 */
@Component
public class SmsSenderStub implements SmsSender {
    private static final Logger log = LoggerFactory.getLogger(SmsSenderStub.class);

    /**
     * Конструктор по умолчанию.
     */
    public SmsSenderStub() {
    }

    @Override
    public void sendSms(String msisdn, String code) {
        // Заглушка: просто логируем отправку. В проде код не должен попадать в логи уровня INFO
        log.info("[OTP] Отправка кода на msisdn=***{}: {}", mask(msisdn), "***");
        log.debug("[OTP][DEBUG] Код для msisdn={}: {}", msisdn, code);
    }

    /**
     * Маскирует номер телефона, оставляя видимыми только последние 4 цифры.
     *
     * @param msisdn исходный номер
     * @return маскированный номер
     */
    private String mask(String msisdn) {
        if (msisdn == null || msisdn.length() < 4) return "****";
        return "***" + msisdn.substring(msisdn.length() - 4);
    }
}
