package ru.sifox.common.auth.otp.otpstarter.service;

import java.time.Instant;
import java.util.Optional;

public interface OtpStore {
    record OtpRecord(String msisdn, String requestId, String code, Instant createdAt, Instant expiresAt,
                     int attempts, Instant lastSentAt, int sentCountToday) {}

    Optional<OtpRecord> get(String msisdn, String requestId);
    void save(OtpRecord record);
    void delete(String msisdn, String requestId);

    /**
     * Получить последнюю запись по msisdn (для проверки интервалов/лимитов), если есть активная.
     */
    Optional<OtpRecord> getLatestByMsisdn(String msisdn);

    default Optional<OtpRecord> get(String msisdn) {
        return getLatestByMsisdn(msisdn);
    }

    default void delete(String msisdn) {
        getLatestByMsisdn(msisdn).ifPresent(rec -> delete(msisdn, rec.requestId()));
    }
}
