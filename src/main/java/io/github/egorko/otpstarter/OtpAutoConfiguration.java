package io.github.egorko.otpstarter;

import io.github.egorko.otpstarter.mock.InMemoryOtpStore;
import io.github.egorko.otpstarter.mock.SmsSenderStub;
import io.github.egorko.otpstarter.properties.OtpProperties;
import io.github.egorko.otpstarter.service.OtpService;
import io.github.egorko.otpstarter.service.OtpStore;
import io.github.egorko.otpstarter.service.SmsSender;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Автоконфигурация для OTP-стартера.
 */
@AutoConfiguration
@EnableConfigurationProperties(OtpProperties.class)
public class OtpAutoConfiguration {

    /**
     * Конструктор по умолчанию.
     */
    public OtpAutoConfiguration() {
    }

    /**
     * Создает бин хранилища OTP в памяти по умолчанию, если другой бин не определен.
     *
     * @return реализация {@link OtpStore} в памяти
     */
    @Bean
    @ConditionalOnMissingBean
    public OtpStore otpStore() {
        return new InMemoryOtpStore();
    }

    /**
     * Создает бин-заглушку для отправки SMS, если другой бин не определен.
     *
     * @return реализация {@link SmsSender} для логирования SMS
     */
    @Bean
    @ConditionalOnMissingBean
    public SmsSender smsSender() {
        return new SmsSenderStub();
    }

    /**
     * Создает бин сервиса OTP.
     *
     * @param store хранилище кодов
     * @param sender сервис отправки SMS
     * @param properties настройки модуля
     * @return настроенный экземпляр {@link OtpService}
     */
    @Bean
    @ConditionalOnMissingBean
    public OtpService otpService(OtpStore store, SmsSender sender, OtpProperties properties) {
        return new OtpService(store, sender, properties);
    }
}
