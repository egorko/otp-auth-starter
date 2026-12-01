package io.github.egorko.otpstarter.mock;

import io.github.egorko.otpstarter.service.OtpStore;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

/**
 * Реализация {@link OtpStore} в памяти для тестирования и разработки.
 * <p>
 * Только для одного инстанса приложения: в кластере состояние не разделяется. Для нескольких
 * инстансов нужна собственная реализация {@link OtpStore} с атомарными операциями.
 * <p>
 * Устаревшие данные чистятся лениво (при обращениях, не чаще раза в минуту), без фоновых потоков:
 * записи с кодом хранятся до {@code expiresAt + 1 час} (чтобы отвечать EXPIRED), счётчики отправок -
 * не дольше суток после последней отправки.
 */
public class InMemoryOtpStore implements OtpStore {
    private static final Duration EXPIRED_RETENTION = Duration.ofHours(1);
    private static final Duration COUNTERS_RETENTION = Duration.ofDays(1);
    private static final long PURGE_PERIOD_MS = 60_000L;

    private final Map<String, OtpRecord> codes = new ConcurrentHashMap<>();
    private final Map<String, SendCounters> counters = new ConcurrentHashMap<>();
    private final AtomicLong nextPurgeAt = new AtomicLong(Long.MIN_VALUE);
    private final Clock clock;

    /**
     * Конструктор по умолчанию.
     */
    public InMemoryOtpStore() {
        this(Clock.systemUTC());
    }

    /**
     * Конструктор с заданными часами (для тестов).
     *
     * @param clock источник времени
     */
    public InMemoryOtpStore(Clock clock) {
        this.clock = clock;
    }

    private boolean alive(OtpRecord rec, Instant now) {
        return rec != null && !rec.expiresAt().plus(EXPIRED_RETENTION).isBefore(now);
    }

    private boolean countersAlive(SendCounters c, Instant now) {
        return c != null && !c.lastSentAt().plus(COUNTERS_RETENTION).isBefore(now);
    }

    private void purgeIfDue() {
        Instant now = clock.instant();
        long ms = now.toEpochMilli();
        long next = nextPurgeAt.get();
        if (ms < next || !nextPurgeAt.compareAndSet(next, ms + PURGE_PERIOD_MS)) {
            return;
        }
        codes.values().removeIf(r -> !alive(r, now));
        counters.values().removeIf(c -> !countersAlive(c, now));
    }

    @Override
    public Optional<OtpRecord> get(String msisdn, String requestId) {
        return getLatestByMsisdn(msisdn).filter(r -> r.requestId().equals(requestId));
    }

    @Override
    public void save(OtpRecord record) {
        purgeIfDue();
        codes.put(record.msisdn(), record);
    }

    @Override
    public void delete(String msisdn, String requestId) {
        codes.computeIfPresent(msisdn, (m, rec) -> rec.requestId().equals(requestId) ? null : rec);
    }

    @Override
    public Optional<OtpRecord> getLatestByMsisdn(String msisdn) {
        OtpRecord rec = codes.get(msisdn);
        return alive(rec, clock.instant()) ? Optional.of(rec) : Optional.empty();
    }

    @Override
    public Optional<SendCounters> getSendCounters(String msisdn) {
        SendCounters c = counters.get(msisdn);
        return countersAlive(c, clock.instant()) ? Optional.of(c) : Optional.empty();
    }

    @Override
    public SendCounters updateSendCounters(String msisdn, UnaryOperator<SendCounters> updater) {
        purgeIfDue();
        Instant now = clock.instant();
        return counters.compute(msisdn, (m, cur) -> updater.apply(countersAlive(cur, now) ? cur : null));
    }

    @Override
    public void replaceCode(OtpRecord record) {
        purgeIfDue();
        codes.put(record.msisdn(), record);
    }

    @Override
    public void rollbackSend(String msisdn, SendCounters previousCounters, SendCounters sentCounters,
                             OtpRecord previousCode, String sentRequestId) {
        codes.compute(msisdn, (m, cur) ->
                cur != null && cur.requestId().equals(sentRequestId) ? previousCode : cur);
        counters.compute(msisdn, (m, cur) -> sentCounters.equals(cur) ? previousCounters : cur);
    }

    @Override
    public Optional<AttemptResult> incrementAttempts(String msisdn, String requestId, int maxAttempts) {
        Instant now = clock.instant();
        AttemptResult[] out = new AttemptResult[1];
        codes.computeIfPresent(msisdn, (m, rec) -> {
            if (!alive(rec, now) || !rec.requestId().equals(requestId)) {
                return rec;
            }
            if (rec.attempts() >= maxAttempts) {
                out[0] = new AttemptResult(false, rec);
                return rec;
            }
            var updated = new OtpRecord(rec.msisdn(), rec.requestId(), rec.code(), rec.createdAt(), rec.expiresAt(),
                    rec.attempts() + 1, rec.lastSentAt(), rec.sentCountToday(),
                    rec.intervalStartAt(), rec.sentCountInInterval());
            out[0] = new AttemptResult(true, updated);
            return updated;
        });
        return Optional.ofNullable(out[0]);
    }

    @Override
    public boolean consume(String msisdn, String requestId) {
        Instant now = clock.instant();
        boolean[] removed = new boolean[1];
        codes.computeIfPresent(msisdn, (m, rec) -> {
            if (alive(rec, now) && rec.requestId().equals(requestId)) {
                removed[0] = true;
                return null;
            }
            return rec;
        });
        return removed[0];
    }
}
