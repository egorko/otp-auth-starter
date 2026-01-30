package io.github.egorko.otpstarter.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Настройки модуля OTP.
 */
@ConfigurationProperties(prefix = "otp")
@Getter
@Setter
public class OtpProperties {
    /**
     * Конструктор по умолчанию.
     */
    public OtpProperties() {
    }

    /**
     * Маска номера телефона для валидации. Например: 7xxxxxxxxxx.
     */
    private String phoneMask;

    /**
     * Длина генерируемого цифрового кода.
     */
    private int codeLength = 6;

    /**
     * Время жизни кода в секундах (TTL).
     */
    private int ttlSec = 300;

    /**
     * Максимальное количество попыток ввода кода.
     */
    private int maxAttempts = 5;

    /**
     * Минимальный интервал в секундах между повторными отправками кода.
     */
    private int minResendIntervalSec = 30;

    /**
     * Дневной лимит на количество отправленных кодов на один номер.
     */
    private int dailyLimit = 5;

    /**
     * Ограничение количества запросов в заданный интервал времени.
     * Если 0, ограничение не применяется.
     */
    private int rateLimitCount = 0;

    /**
     * Интервал времени для ограничения запросов в минутах.
     */
    private int rateLimitIntervalMin = 10;

    /**
     * Флаг режима разработки: если true, возвращает код в ответе на запрос.
     */
    private boolean devReturnCode = false;

    /**
     * Обязательность requestId при проверке кода.
     */
    private boolean requestIdRequired = true;
}
