# OTP Starter

Spring Boot Starter для реализации функционала одноразовых паролей (OTP) через SMS.

## Подключение

Добавьте зависимость в ваш проект:

### Gradle
```gradle
dependencies {
    implementation 'io.github.egorko:otp-starter:0.0.5'
}
```

### Maven
```xml
<dependency>
    <groupId>io.github.egorko</groupId>
    <artifactId>otp-starter</artifactId>
    <version>0.0.5</version>
</dependency>
```

## Настройки

Все настройки осуществляются через префикс `otp` в `application.yaml` или `application.properties`.

| Параметр | Описание                                                                                | Значение по умолчанию |
| :--- |:----------------------------------------------------------------------------------------|:----------------------|
| `otp.phone-mask` | Маска номера телефона для валидации (`x`/`X` - любая цифра, всё до первой `x` - обязательный префикс). Если пусто - валидация не производится | null                  |
| `otp.code-length` | Длина генерируемого кода                                                                | `6`                   |
| `otp.ttl-sec` | Время жизни кода в секундах                                                             | `300`                 |
| `otp.max-attempts` | Максимальное количество попыток ввода кода                                              | `5`                   |
| `otp.min-resend-interval-sec` | Минимальный интервал между повторными отправками (сек)                                  | `30`                  |
| `otp.daily-limit` | Дневной лимит отправок на один номер                                                    | `5`                   |
| `otp.rate-limit-count` | Лимит отправок за интервал (0 - выключен) | `0` |
| `otp.rate-limit-interval-min` | Длина интервала для `rate-limit-count`, минут | `10` |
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
Хранит две независимые вещи: текущий код номера (активен один код на номер) и счётчики отправок
(`SendCounters`: `lastSentAt`, `sentCountToday`, `intervalStartAt`, `sentCountInInterval`).
Счётчики **не должны** удаляться вместе с кодом - иначе обходятся лимиты.

```java
public interface OtpStore {
    // абстрактные (как раньше)
    Optional<OtpRecord> get(String msisdn, String requestId);
    void save(OtpRecord record);
    void delete(String msisdn, String requestId);
    Optional<OtpRecord> getLatestByMsisdn(String msisdn);

    // default-методы (есть реализация для старых хранилищ, но она неатомарна)
    default Optional<OtpRecord> get(String msisdn);
    default void delete(String msisdn);
    default Optional<SendCounters> getSendCounters(String msisdn);
    default SendCounters updateSendCounters(String msisdn, UnaryOperator<SendCounters> updater); // атомарно: проверка лимитов + инкремент
    default void replaceCode(OtpRecord record);                      // новый код, прежние инвалидируются
    default Optional<AttemptResult> incrementAttempts(String msisdn, String requestId, int maxAttempts); // атомарно, не выше maxAttempts
    default boolean consume(String msisdn, String requestId);        // атомарно удалить код после успеха
    default void rollbackSend(String msisdn, SendCounters previousCounters, SendCounters sentCounters,
                              OtpRecord previousCode, String sentRequestId); // откат при сбое SmsSender
}
```
`rollbackSend` вызывается, если `SmsSender` бросил исключение: условно (только если текущий код номера -
`sentRequestId`, а счётчики равны `sentCounters`) возвращает прежние счётчики и прежний код (`null` - их не было),
не затирая данные параллельного запроса. Реализация по умолчанию для старых хранилищ неатомарна: возвращает прежнюю
запись с кодом (счётчики у них внутри неё) или удаляет новую, если прежней не было.
Старые реализации, переопределяющие только абстрактные методы, продолжают работать, но счётчики
отправок у них живут внутри записи с кодом и теряются при её удалении. Для промышленного
использования переопределите default-методы, храня счётчики отдельно и выполняя операции атомарно.

> **`InMemoryOtpStore` не для кластера.** Он держит состояние в памяти одного процесса. Для нескольких
> инстансов нужна своя реализация `OtpStore` (например, Redis/БД) с атомарными операциями
> (`updateSendCounters`, `incrementAttempts`, `consume`). Устаревшие записи чистятся лениво, без фоновых
> потоков: код хранится до `expiresAt + 1 час` (чтобы отвечать `EXPIRED`), счётчики отправок - не дольше суток
> после последней отправки (поэтому интервальный лимит длиннее суток in-memory хранилищем не поддерживается).

## Использование

Основным компонентом для взаимодействия является `OtpService`.

### Запрос кода
```java
OtpService.RequestResult result = otpService.requestCode("79991234567");
```

Если `SmsSender.sendSms` бросает исключение, `requestCode` перед пробросом возвращает счётчики отправок и прежний код
в состояние до запроса (`OtpStore.rollbackSend`): сбой шлюза не тратит лимиты и не инвалидирует прежний код, повторный
запрос не упирается в `TOO_SOON`. Исключение шлюза пробрасывается как есть, без обёртки в `OtpException`;
если упал и сам откат, его исключение добавляется в `suppressed`. Обрабатывать сбой (например, ответить 502) должно
приложение. Реализация `SmsSender` обязана бросать исключение при неудаче, а не глотать её: иначе пользователь
получит «код отправлен», а SMS не уйдёт.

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

### Результат запроса кода (`RequestResult`)
| Поле | Описание |
| :--- | :--- |
| `requestId` | идентификатор запроса |
| `retryAfterSec`, `retryAfterTime` | минимальный интервал до следующей отправки (`otp.min-resend-interval-sec`) |
| `devDebugCode` | код (только при `otp.dev-return-code=true`) |
| `codeLength`, `ttlSec`, `maxAttempts` | параметры кода из настроек |

### Результат проверки (`VerifyResult(success, reason, attemptsLeft)`)
Лимит `maxAttempts` - это число *попыток ввода* (каждая попытка учитывается до сравнения кода, в том числе верная).
`attemptsLeft`: при `WRONG_CODE` и `SUCCESS` - `maxAttempts` минус число сделанных попыток, включая текущую
(после последней допустимой попытки `0`); при остальных причинах `0`.
Старый конструктор `VerifyResult(boolean, Reason)` сохранён (`attemptsLeft = 0`).

### DTO для REST-обёрток
`OtpRequestResponseDto.from(RequestResult)` / `.sendError(OtpException)` и `OtpVerifyResponseDto.from(VerifyResult)` - готовые
структуры ответа (в них те же `codeLength`, `ttlSec`, `maxAttempts`, `retryAfter*`, `attemptsLeft`). Используются по желанию, сервис их не требует.

### Исключения
| Исключение | Когда |
| :--- | :--- |
| `OtpException` (`getError()`: `TOO_SOON`, `DAILY_LIMIT_EXCEEDED`, `RATE_LIMIT_EXCEEDED`) | превышены лимиты запроса кода |
| `InvalidMsisdnException` (`extends IllegalArgumentException`) | номер пуст или не соответствует маске |
| `RequestIdRequiredException` (`extends IllegalArgumentException`) | `requestId` обязателен, но не передан |

`OtpException` содержит `getRetryAfterSec()` (секунд, округление вверх) и `getRetryAfterTime()`:
`TOO_SOON` - до `lastSentAt + min-resend-interval-sec`; `DAILY_LIMIT_EXCEEDED` - до 00:00 UTC следующих суток
(счётчик ведётся по UTC-дню); `RATE_LIMIT_EXCEEDED` - до `intervalStartAt + rate-limit-interval-min`.
Для исключения, созданного старым конструктором, оба поля `null`.

### Состояния кода и переходы
Лимиты отправок (`TOO_SOON`/дневной/интервальный) считаются отдельно от кода и не сбрасываются ни
успешной проверкой, ни исчерпанием попыток, ни истечением кода. Новый `requestCode` инвалидирует все прежние коды номера.

| Состояние записи | Ввод | Результат | Новое состояние |
| :--- | :--- | :--- | :--- |
| нет записи (не запрашивался, чужой/старый `requestId`, заменён новым, использован, удалён по давности) | любой | `SYSTEM_ERROR` | - |
| активна, попыток < `maxAttempts` | верный | `SUCCESS`, `attemptsLeft` = остаток после этой попытки | запись удалена (код одноразовый) |
| активна, попыток < `maxAttempts` | неверный | `WRONG_CODE`, `attemptsLeft = maxAttempts - n` | `n+1` попыток |
| активна, попыток = `maxAttempts` | любой, в т.ч. верный | `MAX_ATTEMPTS_REACHED` | без изменений (запись не удаляется до конца TTL или нового запроса кода) |
| TTL истёк (запись ещё хранится) | любой | `EXPIRED` | без изменений |

Пример при `maxAttempts=5`: 1-й..4-й неверный ввод - `WRONG_CODE` с `attemptsLeft` 4..1, 5-й - `WRONG_CODE` с `attemptsLeft=0`,
6-й и далее - `MAX_ATTEMPTS_REACHED`. Верный код на последней допустимой попытке принимается (`SUCCESS`, `attemptsLeft=0`). Попытка резервируется атомарно до сравнения, поэтому параллельный перебор не может превысить `maxAttempts` сравнений, даже если верный код среди догадок.
Коды сравниваются за постоянное время (`MessageDigest.isEqual`).

### Прочее
- `OtpService` имеет дополнительный конструктор с `java.time.Clock` (для тестов); бин по умолчанию использует системные часы UTC.
- Стартер не содержит `application.yaml` с умолчаниями: всё задаётся в приложении-потребителе.
