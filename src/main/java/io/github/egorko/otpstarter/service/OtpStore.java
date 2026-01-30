package io.github.egorko.otpstarter.service;

import java.time.Instant;
import java.util.Optional;

/**
 * Интерфейс хранилища для OTP записей.
 */
public interface OtpStore {
    /**
     * Запись о сгенерированном OTP коде.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     * @param code сгенерированный код
     * @param createdAt время создания
     * @param expiresAt время истечения срока действия
     * @param attempts количество совершенных попыток ввода
     * @param lastSentAt время последней отправки
     * @param sentCountToday количество отправленных кодов за текущие сутки
     * @param intervalStartAt время начала текущего интервала ограничения
     * @param sentCountInInterval количество отправленных кодов в текущем интервале
     */
    record OtpRecord(String msisdn, String requestId, String code, Instant createdAt, Instant expiresAt,
                     int attempts, Instant lastSentAt, int sentCountToday,
                     Instant intervalStartAt, int sentCountInInterval) {}

    /**
     * Получить запись по номеру телефона и идентификатору запроса.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     * @return {@link Optional} с найденной записью или пусто, если не найдена
     */
    Optional<OtpRecord> get(String msisdn, String requestId);

    /**
     * Сохранить или обновить запись.
     *
     * @param record запись для сохранения
     */
    void save(OtpRecord record);

    /**
     * Удалить запись.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     */
    void delete(String msisdn, String requestId);

    /**
     * Получить последнюю запись по msisdn (для проверки интервалов/лимитов), если есть активная.
     *
     * @param msisdn номер телефона
     * @return {@link Optional} с последней записью
     */
    Optional<OtpRecord> getLatestByMsisdn(String msisdn);

    /**
     * Получить последнюю активную запись по msisdn.
     *
     * @param msisdn номер телефона
     * @return {@link Optional} с записью
     */
    default Optional<OtpRecord> get(String msisdn) {
        return getLatestByMsisdn(msisdn);
    }

    /**
     * Удалить последнюю активную запись по msisdn.
     *
     * @param msisdn номер телефона
     */
    default void delete(String msisdn) {
        getLatestByMsisdn(msisdn).ifPresent(rec -> delete(msisdn, rec.requestId()));
    }
}
