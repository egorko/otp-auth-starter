package ru.sifox.common.auth.otp.otpstarter.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import ru.sifox.common.auth.otp.otpstarter.properties.OtpProperties;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class OtpService {

    private final OtpStore store;
    private final SmsSender sender;
    private final OtpProperties properties;
    private final SecureRandom random = new SecureRandom();

    public record RequestResult(String requestId, int retryAfterSec, Instant retryAfterTime, String devDebugCode) {}

    public RequestResult requestCode(String rawMsisdn) {
        String msisdn = normalizeMsisdn(rawMsisdn);
        validateMsisdn(msisdn);

        var now = Instant.now();
        var latestOpt = store.getLatestByMsisdn(msisdn);
        if (latestOpt.isPresent()) {
            var latest = latestOpt.get();
            // 1) Сначала соблюдаем минимальный интервал между повторами и возвращаем действующий код (в dev-режиме)
            if (now.isBefore(latest.lastSentAt().plusSeconds(properties.getMinResendIntervalSec()))) {
                var nextAllowed = latest.lastSentAt().plusSeconds(properties.getMinResendIntervalSec());
                int retryAfterSec = (int) (nextAllowed.getEpochSecond() - now.getEpochSecond());
                return new RequestResult(latest.requestId(), Math.max(retryAfterSec, 0), nextAllowed, properties.isDevReturnCode() ? latest.code() : null);
            }
            // 2) Затем проверяем дневной лимит: по достижении — не выдаём новый код и не раскрываем devDebugCode
            int sentToday = latest.sentCountToday();
            if (sentToday >= properties.getDailyLimit()) {
                throw new IllegalStateException("Too many requests. Try again later.");
            }
        }

        String code = generateNumericCode(properties.getCodeLength());
        String requestId = UUID.randomUUID().toString();
        var record = new OtpStore.OtpRecord(
                msisdn,
                requestId,
                code,
                now,
                now.plusSeconds(properties.getTtlSec()),
                0,
                now,
                latestOpt.map(r -> sameUtcDay(r.lastSentAt(), now) ? r.sentCountToday() + 1 : 1).orElse(1)
        );
        store.save(record);
        sender.sendSms(msisdn, code);
        var nextAllowed = now.plusSeconds(properties.getMinResendIntervalSec());
        return new RequestResult(requestId, properties.getMinResendIntervalSec(), nextAllowed, properties.isDevReturnCode() ? code : null);
    }

    public record VerifyResult(boolean success) {}

    public VerifyResult verifyCode(String rawMsisdn, String requestId, String code) {
        String msisdn = normalizeMsisdn(rawMsisdn);
        validateMsisdn(msisdn);

        if (properties.isRequestIdRequired() && requestId == null) {
            throw new IllegalArgumentException("requestId is required");
        }

        var now = Instant.now();
        var recOpt = (requestId != null) ? store.get(msisdn, requestId) : store.get(msisdn);

        if (recOpt.isEmpty()) return new VerifyResult(false);
        var rec = recOpt.get();

        if (now.isAfter(rec.expiresAt())) {
            store.delete(msisdn, rec.requestId());
            return new VerifyResult(false);
        }
        if (rec.attempts() + 1 > properties.getMaxAttempts()) {
            store.delete(msisdn, rec.requestId());
            return new VerifyResult(false);
        }
        if (!rec.code().equals(code)) {
            var updated = new OtpStore.OtpRecord(rec.msisdn(), rec.requestId(), rec.code(), rec.createdAt(), rec.expiresAt(), rec.attempts() + 1, rec.lastSentAt(), rec.sentCountToday());
            store.save(updated);
            return new VerifyResult(false);
        }
        // success
        store.delete(msisdn, rec.requestId());
        return new VerifyResult(true);
    }

    private String generateNumericCode(int length) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < length; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }

    private String normalizeMsisdn(String msisdn) {
        if (msisdn == null) return null;
        return msisdn.replaceAll("\\D", "");
    }

    private void validateMsisdn(String msisdn) {
        String mask = properties.getPhoneMask();
        String prefix = mask.contains("x") ? mask.split("x")[0] : mask;
        int length = mask.length();

        if (msisdn == null || msisdn.length() != length || !msisdn.startsWith(prefix)) {
            throw new IllegalArgumentException(String.format("Invalid phone number format. Must start with %s and have length %d", prefix, length));
        }
    }

    private boolean sameUtcDay(Instant a, Instant b) {
        if (a == null || b == null) return false;
        LocalDate da = a.atZone(ZoneOffset.UTC).toLocalDate();
        LocalDate db = b.atZone(ZoneOffset.UTC).toLocalDate();
        return da.equals(db);
    }
}
