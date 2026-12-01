package io.github.egorko.otpstarter.service;

import io.github.egorko.otpstarter.exception.InvalidMsisdnException;
import io.github.egorko.otpstarter.exception.OtpException;
import io.github.egorko.otpstarter.exception.RequestIdRequiredException;
import io.github.egorko.otpstarter.properties.OtpProperties;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Сервис для управления процессом одноразовых паролей (OTP).
 * Обеспечивает генерацию, отправку и проверку кодов.
 */
@Slf4j
public class OtpService {

    private final OtpStore store;
    private final SmsSender sender;
    private final OtpProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    /**
     * Конструктор сервиса OTP.
     *
     * @param store хранилище кодов
     * @param sender сервис отправки SMS
     * @param properties настройки модуля
     */
    public OtpService(OtpStore store, SmsSender sender, OtpProperties properties) {
        this(store, sender, properties, Clock.systemUTC());
    }

    /**
     * Конструктор сервиса OTP с заданными часами (для тестов).
     *
     * @param store хранилище кодов
     * @param sender сервис отправки SMS
     * @param properties настройки модуля
     * @param clock источник времени
     */
    public OtpService(OtpStore store, SmsSender sender, OtpProperties properties, Clock clock) {
        this.store = store;
        this.sender = sender;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Результат запроса кода.
     *
     * @param requestId идентификатор запроса
     * @param retryAfterSec минимальный интервал до возможности повторного запроса в секундах
     * @param retryAfterTime точное время возможности повторного запроса
     * @param devDebugCode код (только в dev-режиме)
     * @param codeLength длина отправленного кода
     * @param ttlSec срок жизни кода в секундах
     * @param maxAttempts максимальное количество попыток ввода кода
     */
    public record RequestResult(String requestId, int retryAfterSec, Instant retryAfterTime, String devDebugCode,
                                int codeLength, int ttlSec, int maxAttempts) {

        /**
         * Конструктор для совместимости со старым составом полей (параметры кода = 0).
         *
         * @param requestId идентификатор запроса
         * @param retryAfterSec время до возможности повторного запроса в секундах
         * @param retryAfterTime точное время возможности повторного запроса
         * @param devDebugCode код (только в dev-режиме)
         */
        public RequestResult(String requestId, int retryAfterSec, Instant retryAfterTime, String devDebugCode) {
            this(requestId, retryAfterSec, retryAfterTime, devDebugCode, 0, 0, 0);
        }
    }

    /**
     * Запросить новый код подтверждения для указанного номера телефона.
     * Проверяет лимиты на отправку и интервалы между запросами. Прежние коды номера инвалидируются.
     *
     * @param rawMsisdn номер телефона в любом формате
     * @return результат запроса {@link RequestResult}
     * @throws OtpException если превышены лимиты (минимальный интервал, дневной или интервальный)
     * @throws InvalidMsisdnException если формат номера невалиден
     * @throws RuntimeException исключение {@link SmsSender#sendSms} пробрасывается как есть (без обёртки): перед этим
     *         счётчики отправок и прежний код возвращаются в состояние до запроса
     *         ({@link OtpStore#rollbackSend}), так что сбой шлюза не расходует лимиты и не инвалидирует прежний код
     */
    public RequestResult requestCode(String rawMsisdn) {
        String msisdn = normalizeMsisdn(rawMsisdn);
        validateMsisdn(msisdn);

        var now = clock.instant();

        // Атомарно: проверка лимитов и увеличение счётчиков отправок. При превышении бросает OtpException.
        // Прежние счётчики запоминаются для отката, если SMS не уйдёт (updater получает актуальное значение).
        var previousCounters = new AtomicReference<OtpStore.SendCounters>();
        var counters = store.updateSendCounters(msisdn, current -> {
            previousCounters.set(current);
            return nextCounters(current, now);
        });
        var previousCode = store.get(msisdn).orElse(null);

        String code = generateNumericCode(properties.getCodeLength());
        String requestId = UUID.randomUUID().toString();

        var record = new OtpStore.OtpRecord(
                msisdn,
                requestId,
                code,
                now,
                now.plusSeconds(properties.getTtlSec()),
                0,
                counters.lastSentAt(),
                counters.sentCountToday(),
                counters.intervalStartAt(),
                counters.sentCountInInterval()
        );
        store.replaceCode(record);
        try {
            sender.sendSms(msisdn, code);
        } catch (RuntimeException e) {
            // SMS не ушла: возвращаем счётчики и прежний код, чтобы сбой шлюза не съедал лимиты пользователя.
            try {
                store.rollbackSend(msisdn, previousCounters.get(), counters, previousCode, requestId);
            } catch (RuntimeException rollbackFailure) {
                e.addSuppressed(rollbackFailure);
            }
            throw e;
        }
        var nextAllowed = now.plusSeconds(properties.getMinResendIntervalSec());
        return new RequestResult(requestId, properties.getMinResendIntervalSec(), nextAllowed,
                properties.isDevReturnCode() ? code : null,
                properties.getCodeLength(), properties.getTtlSec(), properties.getMaxAttempts());
    }

    private OtpStore.SendCounters nextCounters(OtpStore.SendCounters latest, Instant now) {
        long intervalSec = properties.getRateLimitIntervalMin() * 60L;
        if (latest == null) {
            return new OtpStore.SendCounters(now, 1, now, 1);
        }
        // 1) Сначала соблюдаем минимальный интервал между повторами
        if (properties.getMinResendIntervalSec() > 0) {
            Instant allowedAt = latest.lastSentAt().plusSeconds(properties.getMinResendIntervalSec());
            if (now.isBefore(allowedAt)) {
                throw new OtpException("Too many requests. Try again later.", RequestError.TOO_SOON,
                        secondsUntil(now, allowedAt), allowedAt);
            }
        }
        // 2) Затем дневной лимит (счётчик по UTC-дню): по достижении не выдаём новый код
        int sentToday = sameUtcDay(latest.lastSentAt(), now) ? latest.sentCountToday() : 0;
        if (properties.getDailyLimit() > 0 && sentToday >= properties.getDailyLimit()) {
            Instant nextDay = now.atZone(ZoneOffset.UTC).toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
            throw new OtpException("Too many requests. Try again later.", RequestError.DAILY_LIMIT_EXCEEDED,
                    secondsUntil(now, nextDay), nextDay);
        }
        // 3) Интервальный лимит (например, 3 отправки за 10 минут)
        Instant intervalEnd = latest.intervalStartAt().plusSeconds(intervalSec);
        boolean inInterval = now.isBefore(intervalEnd);
        if (properties.getRateLimitCount() > 0 && inInterval && latest.sentCountInInterval() >= properties.getRateLimitCount()) {
            throw new OtpException("Rate limit exceeded. Try again later.", RequestError.RATE_LIMIT_EXCEEDED,
                    secondsUntil(now, intervalEnd), intervalEnd);
        }
        Instant intervalStartAt = inInterval ? latest.intervalStartAt() : now;
        int sentInInterval = inInterval ? latest.sentCountInInterval() + 1 : 1;
        return new OtpStore.SendCounters(now, sentToday + 1, intervalStartAt, sentInInterval);
    }

    private static int secondsUntil(Instant from, Instant to) {
        Duration d = Duration.between(from, to);
        long sec = d.getSeconds() + (d.getNano() > 0 ? 1 : 0);
        return (int) Math.max(1, Math.min(sec, Integer.MAX_VALUE));
    }

    /**
     * Возможные ошибки при запросе OTP.
     */
    public enum RequestError {
        /** Превышен дневной лимит на количество отправленных кодов. */
        DAILY_LIMIT_EXCEEDED,
        /** Превышен лимит запросов (rate limit) за определенный интервал времени. */
        RATE_LIMIT_EXCEEDED,
        /** Слишком частые запросы (не соблюден минимальный интервал между отправками). */
        TOO_SOON
    }

    /**
     * Возможные причины результата проверки OTP.
     */
    public enum Reason {
        /** Успешное выполнение проверки. */
        SUCCESS,
        /** Системная ошибка (запись о коде не найдена: не запрашивался, неверный requestId, код заменён новым, успешно использован или удалён по давности). */
        SYSTEM_ERROR,
        /** Срок действия кода истек. */
        EXPIRED,
        /** Превышено максимальное количество попыток ввода кода. */
        MAX_ATTEMPTS_REACHED,
        /** Введен неверный код. */
        WRONG_CODE
    }

    /**
     * Результат проверки кода.
     *
     * @param success true, если код верный и не просрочен
     * @param reason детали результата проверки
     * @param attemptsLeft сколько попыток ввода осталось (для WRONG_CODE и SUCCESS; для остальных причин 0)
     */
    public record VerifyResult(boolean success, Reason reason, int attemptsLeft) {

        /**
         * Конструктор для совместимости со старым составом полей ({@code attemptsLeft = 0}).
         *
         * @param success true, если код верный и не просрочен
         * @param reason детали результата проверки
         */
        public VerifyResult(boolean success, Reason reason) {
            this(success, reason, 0);
        }
    }

    /**
     * Проверить введенный пользователем код.
     * При успешной проверке запись о коде удаляется (счётчики отправок сохраняются).
     * При неверном вводе атомарно увеличивается счетчик попыток. После исчерпания попыток запись
     * не удаляется: все дальнейшие вводы (даже верного кода) дают MAX_ATTEMPTS_REACHED до конца TTL
     * или до нового запроса кода. После истечения TTL - EXPIRED, пока хранилище не удалило запись.
     *
     * @param rawMsisdn номер телефона
     * @param requestId идентификатор запроса (может быть null, если не обязателен)
     * @param code введенный код
     * @return результат проверки {@link VerifyResult}
     * @throws InvalidMsisdnException если формат номера невалиден
     * @throws RequestIdRequiredException если requestId обязателен, но не передан
     */
    public VerifyResult verifyCode(String rawMsisdn, String requestId, String code) {
        String msisdn = normalizeMsisdn(rawMsisdn);
        validateMsisdn(msisdn);

        if (properties.isRequestIdRequired() && requestId == null) {
            throw new RequestIdRequiredException();
        }

        var now = clock.instant();
        var recOpt = (requestId != null) ? store.get(msisdn, requestId) : store.get(msisdn);

        if (recOpt.isEmpty()) return new VerifyResult(false, Reason.SYSTEM_ERROR, 0);
        var rec = recOpt.get();
        int max = properties.getMaxAttempts();

        if (now.isAfter(rec.expiresAt())) {
            return new VerifyResult(false, Reason.EXPIRED, 0);
        }
        // Попытка резервируется атомарно ДО сравнения кода: иначе параллельные запросы читают один и тот же
        // устаревший счётчик, и верная догадка проходит мимо лимита. Учитывается каждая попытка, в том числе верная.
        var inc = store.incrementAttempts(msisdn, rec.requestId(), max);
        if (inc.isEmpty()) return new VerifyResult(false, Reason.SYSTEM_ERROR, 0);
        if (!inc.get().counted()) return new VerifyResult(false, Reason.MAX_ATTEMPTS_REACHED, 0);
        var counted = inc.get().record();
        int left = Math.max(0, max - counted.attempts());

        if (!codesEqual(counted.code(), code)) {
            return new VerifyResult(false, Reason.WRONG_CODE, left);
        }
        // success: запись расходуется атомарно, повторный ввод того же кода уже не пройдёт
        if (!store.consume(msisdn, counted.requestId())) {
            return new VerifyResult(false, Reason.SYSTEM_ERROR, 0);
        }
        return new VerifyResult(true, Reason.SUCCESS, left);
    }

    /**
     * Сравнение кодов за постоянное время.
     */
    private static boolean codesEqual(String expected, String actual) {
        if (expected == null || actual == null) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Сгенерировать числовой код заданной длины.
     *
     * @param length длина кода
     * @return сгенерированный код
     */
    private String generateNumericCode(int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }

    /**
     * Нормализовать номер телефона (оставить только цифры).
     *
     * @param msisdn исходный номер
     * @return нормализованный номер
     */
    private String normalizeMsisdn(String msisdn) {
        if (msisdn == null) return null;
        return msisdn.replaceAll("\\D", "");
    }

    /**
     * Валидировать номер телефона на соответствие маске. В маске {@code x} и {@code X} - любая цифра,
     * всё до первой такой позиции - обязательный префикс.
     *
     * @param msisdn нормализованный номер
     * @throws InvalidMsisdnException если формат невалиден
     */
    private void validateMsisdn(String msisdn) {
        String mask = properties.getPhoneMask();
        if (mask == null || mask.isEmpty()) {
            if (msisdn == null || msisdn.isEmpty()) {
                throw new InvalidMsisdnException("Phone number is required");
            }
            return;
        }
        int firstX = -1;
        for (int i = 0; i < mask.length(); i++) {
            char c = mask.charAt(i);
            if (c == 'x' || c == 'X') {
                firstX = i;
                break;
            }
        }
        String prefix = firstX >= 0 ? mask.substring(0, firstX) : mask;
        int length = mask.length();

        if (msisdn == null || msisdn.length() != length || !msisdn.startsWith(prefix)) {
            throw new InvalidMsisdnException(String.format("Invalid phone number format. Must start with %s and have length %d", prefix, length));
        }
    }

    /**
     * Проверить, относятся ли два момента времени к одному и тому же дню в UTC.
     *
     * @param a первый момент времени
     * @param b второй момент времени
     * @return true, если это один и тот же день
     */
    private boolean sameUtcDay(Instant a, Instant b) {
        if (a == null || b == null) return false;
        LocalDate da = a.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate db = b.atZone(ZoneOffset.UTC).toLocalDate();
        return da.equals(db);
    }
}
