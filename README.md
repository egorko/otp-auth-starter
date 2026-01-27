# OTP Starter

Spring Boot Starter для реализации функционала одноразовых паролей (OTP) через SMS.

## Подключение

Добавьте зависимость в ваш проект:

### Gradle
```gradle
dependencies {
    implementation 'io.github.egorko:otp-starter:0.0.1-SNAPSHOT'
}
```

### Maven
```xml
<dependency>
    <groupId>io.github.egorko</groupId>
    <artifactId>otp-starter</artifactId>
    <version>0.0.1-SNAPSHOT</version>
</dependency>
```

## Настройки

Все настройки осуществляются через префикс `otp` в `application.yaml` или `application.properties`.

| Параметр | Описание                                                                                | Значение по умолчанию |
| :--- |:----------------------------------------------------------------------------------------|:----------------------|
| `otp.phone-mask` | Маска номера телефона для валидации (x - цифра). Если пусто - валидация не производится | null                  |
| `otp.code-length` | Длина генерируемого кода                                                                | `6`                   |
| `otp.ttl-sec` | Время жизни кода в секундах                                                             | `300`                 |
| `otp.max-attempts` | Максимальное количество попыток ввода кода                                              | `5`                   |
| `otp.min-resend-interval-sec` | Минимальный интервал между повторными отправками (сек)                                  | `30`                  |
| `otp.daily-limit` | Дневной лимит отправок на один номер                                                    | `5`                   |
| `otp.dev-return-code` | Если `true`, сервис будет возвращать код в ответе (для тестирования)                    | `false`               |
| `otp.request-id-required` | Если `true`, параметр `requestId` обязателен при верификации                            | `true`                |

## Интерфейсы для переопределения

Стартер предоставляет реализации по умолчанию для тестирования (`InMemoryOtpStore` и `SmsSenderStub`). Для промышленного использования необходимо реализовать следующие интерфейсы и зарегистрировать их как Spring бины:

### 1. SmsSender
Отвечает за непосредственную отправку SMS.
```java
public interface SmsSender {
    void sendSms(String msisdn, String smsText);
}
```

### 2. OtpStore
Отвечает за хранение кодов и информации о попытках.
```java
public interface OtpStore {
    Optional<OtpRecord> get(String msisdn, String requestId);
    void save(OtpRecord record);
    void delete(String msisdn, String requestId);
    Optional<OtpRecord> getLatestByMsisdn(String msisdn);

    // Добавлены default методы для удобства работы без requestId
    default Optional<OtpRecord> get(String msisdn) {
        return getLatestByMsisdn(msisdn);
    }
    default void delete(String msisdn) {
        getLatestByMsisdn(msisdn).ifPresent(rec -> delete(msisdn, rec.requestId()));
    }
}
```

## Использование

Основным компонентом для взаимодействия является `OtpService`.

### Запрос кода
```java
OtpService.RequestResult result = otpService.requestCode("79991234567");
```

### Проверка кода
```java
// requestId обязателен по умолчанию (otp.request-id-required: true)
OtpService.VerifyResult verifyResult = otpService.verifyCode("79991234567", requestId, "123456");

// Если otp.request-id-required: false, можно передать null вместо requestId
// В этом случае будет проверен последний актуальный код для данного номера
OtpService.VerifyResult verifyResultStateless = otpService.verifyCode("79991234567", null, "123456");

if (verifyResult.success()) {
    // Код верный
}
```
