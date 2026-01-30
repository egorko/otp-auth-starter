package io.github.egorko.otpstarter.service;

import lombok.extern.slf4j.Slf4j;
import io.github.egorko.otpstarter.properties.OtpProperties;
import io.github.egorko.otpstarter.exception.OtpException;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Сервис для управления процессом одноразовых паролей (OTP).
 * Обеспечивает генерацию, отправку и проверку кодов.
 */
@Slf4j
public class OtpService {

    private final OtpStore store;
    private final SmsSender sender;
    private final OtpProperties properties;
    private final SecureRandom random = new SecureRandom();

    /**
     * Конструктор сервиса OTP.
     *
     * @param store хранилище кодов
     * @param sender сервис отправки SMS
     * @param properties настройки модуля
     */
    public OtpService(OtpStore store, SmsSender sender, OtpProperties properties) {
        this.store = store;
        this.sender = sender;
        this.properties = properties;
    }

    /**
     * Результат запроса кода.
     *
     * @param requestId идентификатор запроса
     * @param retryAfterSec время до возможности повторного запроса в секундах
     * @param retryAfterTime точное время возможности повторного запроса
     * @param devDebugCode код (только в dev-режиме)
     */
    public record RequestResult(String requestId, int retryAfterSec, Instant retryAfterTime, String devDebugCode) {}

    /**
     * Запросить новый код подтверждения для указанного номера телефона.
     * Проверяет лимиты на отправку и интервалы между запросами.
     *
     * @param rawMsisdn номер телефона в любом формате
     * @return результат запроса {@link RequestResult}
     * @throws OtpException если превышены лимиты (дневной или интервальный)
     * @throws IllegalArgumentException если формат номера невалиден
     */
    public RequestResult requestCode(String rawMsisdn) {
        String msisdn = normalizeMsisdn(rawMsisdn);
        validateMsisdn(msisdn);

        var now = Instant.now();
        var latestOpt = store.getLatestByMsisdn(msisdn);
        if (latestOpt.isPresent()) {
            var latest = latestOpt.get();
            // 1) Сначала соблюдаем минимальный интервал между повторами
            if (properties.getMinResendIntervalSec()>0 && now.isBefore(latest.lastSentAt().plusSeconds(properties.getMinResendIntervalSec()))) {
                throw new OtpException("Too many requests. Try again later.", RequestError.TOO_SOON);
            }
            // 2) Затем проверяем дневной лимит: по достижении — не выдаём новый код и не раскрываем devDebugCode
            int sentToday = latest.sentCountToday();
            if (properties.getDailyLimit()>0 && sentToday >= properties.getDailyLimit()) {
                throw new OtpException("Too many requests. Try again later.", RequestError.DAILY_LIMIT_EXCEEDED);
            }
            // 3) Проверяем интервальный лимит (например, 3 попытки за 10 минут)
            if (properties.getRateLimitCount() > 0) {
                Instant intervalStart = latest.intervalStartAt();
                int sentInInterval = latest.sentCountInInterval();
                if (now.isBefore(intervalStart.plusSeconds(properties.getRateLimitIntervalMin() * 60L))) {
                    if (sentInInterval >= properties.getRateLimitCount()) {
                        throw new OtpException("Rate limit exceeded. Try again later.", RequestError.RATE_LIMIT_EXCEEDED);
                    }
                }
            }
        }

        String code = generateNumericCode(properties.getCodeLength());
        String requestId = UUID.randomUUID().toString();

        Instant intervalStartAt;
        int sentCountInInterval;

        if (latestOpt.isPresent()) {
            var latest = latestOpt.get();
            if (now.isBefore(latest.intervalStartAt().plusSeconds(properties.getRateLimitIntervalMin() * 60L))) {
                intervalStartAt = latest.intervalStartAt();
                sentCountInInterval = latest.sentCountInInterval() + 1;
            } else {
                intervalStartAt = now;
                sentCountInInterval = 1;
            }
        } else {
            intervalStartAt = now;
            sentCountInInterval = 1;
        }

        var record = new OtpStore.OtpRecord(
                msisdn,
                requestId,
                code,
                now,
                now.plusSeconds(properties.getTtlSec()),
                0,
                now,
                latestOpt.map(r -> sameUtcDay(r.lastSentAt(), now) ? r.sentCountToday() + 1 : 1).orElse(1),
                intervalStartAt,
                sentCountInInterval
        );
        store.save(record);
        sender.sendSms(msisdn, code);
        var nextAllowed = now.plusSeconds(properties.getMinResendIntervalSec());
        return new RequestResult(requestId, properties.getMinResendIntervalSec(), nextAllowed, properties.isDevReturnCode() ? code : null);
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
        /** Системная ошибка (например, запись о коде не найдена). */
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
     */
    public record VerifyResult(boolean success, Reason reason) {}

    /**
     * Проверить введенный пользователем код.
     * При успешной проверке запись о коде удаляется.
     * При неверном вводе увеличивается счетчик попыток.
     *
     * @param rawMsisdn номер телефона
     * @param requestId идентификатор запроса (может быть null, если не обязателен)
     * @param code введенный код
     * @return результат проверки {@link VerifyResult}
     */
    public VerifyResult verifyCode(String rawMsisdn, String requestId, String code) {
        String msisdn = normalizeMsisdn(rawMsisdn);
        validateMsisdn(msisdn);

        if (properties.isRequestIdRequired() && requestId == null) {
            throw new IllegalArgumentException("requestId is required");
        }

        var now = Instant.now();
        var recOpt = (requestId != null) ? store.get(msisdn, requestId) : store.get(msisdn);

        if (recOpt.isEmpty()) return new VerifyResult(false, Reason.SYSTEM_ERROR);
        var rec = recOpt.get();

        if (now.isAfter(rec.expiresAt())) {
            store.delete(msisdn, rec.requestId());
            return new VerifyResult(false, Reason.EXPIRED);
        }
        if (rec.attempts() + 1 > properties.getMaxAttempts()) {
            store.delete(msisdn, rec.requestId());
            return new VerifyResult(false, Reason.MAX_ATTEMPTS_REACHED);
        }
        if (!rec.code().equals(code)) {
            var updated = new OtpStore.OtpRecord(
                    rec.msisdn(), rec.requestId(), rec.code(), rec.createdAt(), rec.expiresAt(),
                    rec.attempts() + 1, rec.lastSentAt(), rec.sentCountToday(),
                    rec.intervalStartAt(), rec.sentCountInInterval()
            );
            store.save(updated);
            return new VerifyResult(false, Reason.WRONG_CODE);
        }
        // success
        store.delete(msisdn, rec.requestId());
        return new VerifyResult(true, Reason.SUCCESS);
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
     * Валидировать номер телефона на соответствие маске.
     *
     * @param msisdn нормализованный номер
     * @throws IllegalArgumentException если формат невалиден
     */
    private void validateMsisdn(String msisdn) {
        String mask = properties.getPhoneMask();
        if (mask == null || mask.isEmpty()) {
            return;
        }
        String prefix = mask.contains("x") ? mask.split("x")[0] : mask;
        int length = mask.length();

        if (msisdn == null || msisdn.length() != length || !msisdn.startsWith(prefix)) {
            throw new IllegalArgumentException(String.format("Invalid phone number format. Must start with %s and have length %d", prefix, length));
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
