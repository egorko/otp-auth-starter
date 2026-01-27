package ru.sifox.common.auth.otp.otpstarter.mock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import ru.sifox.common.auth.otp.otpstarter.service.SmsSender;

@Component
public class SmsSenderStub implements SmsSender {
    private static final Logger log = LoggerFactory.getLogger(SmsSenderStub.class);

    @Override
    public void sendSms(String msisdn, String code) {
        // Заглушка: просто логируем отправку. В проде код не должен попадать в логи уровня INFO
        log.info("[OTP] Отправка кода на msisdn=***{}: {}", mask(msisdn), "***");
        log.debug("[OTP][DEBUG] Код для msisdn={}: {}", msisdn, code);
    }

    private String mask(String msisdn) {
        if (msisdn == null || msisdn.length() < 4) return "****";
        return "***" + msisdn.substring(msisdn.length() - 4);
    }
}
