package io.github.egorko.otpstarter.service;

import io.github.egorko.otpstarter.exception.InvalidMsisdnException;
import io.github.egorko.otpstarter.exception.OtpException;
import io.github.egorko.otpstarter.exception.RequestIdRequiredException;
import io.github.egorko.otpstarter.mock.InMemoryOtpStore;
import io.github.egorko.otpstarter.properties.OtpProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OtpServiceTest {

    /** Управляемые часы: время двигается только вручную. */
    static class MutableClock extends Clock {
        private volatile Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        void set(Instant t) {
            now = t;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final String MSISDN = "79001112233";

    private MutableClock clock;
    private OtpService otpService;
    private OtpProperties properties;
    private InMemoryOtpStore store;
    private SmsSender sender;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2030-01-01T10:00:00Z"));
        store = new InMemoryOtpStore(clock);
        sender = Mockito.mock(SmsSender.class);
        properties = new OtpProperties();
        properties.setPhoneMask("7xxxxxxxxxx");
        otpService = new OtpService(store, sender, properties, clock);
    }

    /** Запрашивает код в dev-режиме и возвращает результат (код доступен в devDebugCode). */
    private OtpService.RequestResult request() {
        properties.setDevReturnCode(true);
        return otpService.requestCode(MSISDN);
    }

    private static String wrong(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    // ---------- валидация номера ----------

    @Test
    void shouldValidateMsisdnCorrectly() {
        otpService.requestCode("79001112233");

        var ex1 = assertThrows(InvalidMsisdnException.class, () -> otpService.requestCode("89001112233"));
        assertEquals("Invalid phone number format. Must start with 7 and have length 11", ex1.getMessage());

        var ex2 = assertThrows(IllegalArgumentException.class, () -> otpService.requestCode("790011122"));
        assertInstanceOf(InvalidMsisdnException.class, ex2);
        assertEquals("Invalid phone number format. Must start with 7 and have length 11", ex2.getMessage());
    }

    /** Другая маска, маска из одних x (пустой префикс) и заглавная X работают одинаково. */
    @ParameterizedTest(name = "маска {0}")
    @CsvSource({
            "375xxxxxxxxx, 375291234567, 37529123, 'Invalid phone number format. Must start with 375 and have length 12'",
            "xxxxxxxxxx, 1234567890, 123, 'Invalid phone number format. Must start with  and have length 10'",
            "7XXXXXXXXXX, 79001112233, 89001112233, 'Invalid phone number format. Must start with 7 and have length 11'"
    })
    void shouldValidateWithDifferentMasks(String mask, String valid, String invalid, String message) {
        properties.setPhoneMask(mask);
        assertDoesNotThrow(() -> otpService.requestCode(valid));
        var ex = assertThrows(InvalidMsisdnException.class, () -> otpService.requestCode(invalid));
        assertEquals(message, ex.getMessage());
    }

    @Test
    void emptyMsisdnIsInvalidEvenWithoutMask() {
        properties.setPhoneMask(null);
        assertThrows(InvalidMsisdnException.class, () -> otpService.requestCode(null));
        assertThrows(InvalidMsisdnException.class, () -> otpService.verifyCode("abc", "id", "1"));
    }

    @Test
    void shouldFailWhenRequestIdIsRequiredButMissing() {
        properties.setRequestIdRequired(true);
        var ex = assertThrows(RequestIdRequiredException.class, () -> otpService.verifyCode(MSISDN, null, "123456"));
        assertEquals("requestId is required", ex.getMessage());
        assertInstanceOf(IllegalArgumentException.class, ex);
    }

    @Test
    void shouldVerifyWithoutRequestId() {
        properties.setRequestIdRequired(false);
        var req = request();
        var result = otpService.verifyCode(MSISDN, null, req.devDebugCode());
        assertTrue(result.success());
        assertEquals(OtpService.Reason.SUCCESS, result.reason());
    }

    // ---------- проверка кода ----------

    @Test
    void wrongCodeReportsDecreasingAttemptsLeftThenBlocksEvenCorrectCodeUntilNewRequest() {
        var req = request();
        // параметры запроса берутся из настроек, SMS уходит с тем же кодом, что вернул сервис
        assertEquals(6, req.codeLength());
        assertEquals(300, req.ttlSec());
        assertEquals(5, req.maxAttempts());
        assertEquals(30, req.retryAfterSec());
        assertEquals(clock.instant().plusSeconds(30), req.retryAfterTime());
        verify(sender).sendSms(MSISDN, req.devDebugCode());

        String bad = wrong(req.devDebugCode());
        for (int i = 1; i <= 5; i++) {
            var r = otpService.verifyCode(MSISDN, req.requestId(), bad);
            assertFalse(r.success());
            assertEquals(OtpService.Reason.WRONG_CODE, r.reason(), "attempt " + i);
            assertEquals(5 - i, r.attemptsLeft(), "attempt " + i);
        }
        var sixth = otpService.verifyCode(MSISDN, req.requestId(), bad);
        assertEquals(OtpService.Reason.MAX_ATTEMPTS_REACHED, sixth.reason());
        assertEquals(0, sixth.attemptsLeft());

        var r = otpService.verifyCode(MSISDN, req.requestId(), req.devDebugCode());
        assertFalse(r.success());
        assertEquals(OtpService.Reason.MAX_ATTEMPTS_REACHED, r.reason());
        // повторно - то же самое (запись не удалена)
        assertEquals(OtpService.Reason.MAX_ATTEMPTS_REACHED,
                otpService.verifyCode(MSISDN, req.requestId(), req.devDebugCode()).reason());

        // новый запрос кода снимает блокировку
        clock.advance(Duration.ofSeconds(31));
        var req2 = request();
        assertTrue(otpService.verifyCode(MSISDN, req2.requestId(), req2.devDebugCode()).success());
    }

    @Test
    void successReportsRemainingAttemptsAndConsumesCode() {
        var req = request();
        otpService.verifyCode(MSISDN, req.requestId(), wrong(req.devDebugCode()));
        var ok = otpService.verifyCode(MSISDN, req.requestId(), req.devDebugCode());
        assertTrue(ok.success());
        // учитывается каждая попытка, в том числе верная: 1 неверная + 1 верная = осталось 3
        assertEquals(3, ok.attemptsLeft());
        // повторное использование того же кода невозможно
        assertEquals(OtpService.Reason.SYSTEM_ERROR,
                otpService.verifyCode(MSISDN, req.requestId(), req.devDebugCode()).reason());
    }

    @Test
    void expiredCodeGivesExpiredNotSystemError() {
        var req = request();
        clock.advance(Duration.ofSeconds(properties.getTtlSec() + 1));
        var r = otpService.verifyCode(MSISDN, req.requestId(), req.devDebugCode());
        assertEquals(OtpService.Reason.EXPIRED, r.reason());
        assertEquals(0, r.attemptsLeft());
        // и повторно тоже EXPIRED, запись не удаляется сразу
        assertEquals(OtpService.Reason.EXPIRED,
                otpService.verifyCode(MSISDN, req.requestId(), req.devDebugCode()).reason());
    }

    @Test
    void systemErrorOnlyWhenNoRecord() {
        assertEquals(OtpService.Reason.SYSTEM_ERROR, otpService.verifyCode(MSISDN, "nope", "123456").reason());
        var req = request();
        assertEquals(OtpService.Reason.SYSTEM_ERROR, otpService.verifyCode(MSISDN, "other-id", "123456").reason());
        assertNotNull(req);
    }

    @Test
    void newRequestInvalidatesPreviousCode() {
        var first = request();
        clock.advance(Duration.ofSeconds(31));
        var second = request();
        assertNotEquals(first.requestId(), second.requestId());

        var old = otpService.verifyCode(MSISDN, first.requestId(), first.devDebugCode());
        assertFalse(old.success());
        assertEquals(OtpService.Reason.SYSTEM_ERROR, old.reason());
        assertTrue(otpService.verifyCode(MSISDN, second.requestId(), second.devDebugCode()).success());
    }

    // ---------- лимиты ----------

    @Test
    void tooSoonHasRetryAfterAndRoundsUp() {
        properties.setMinResendIntervalSec(30);
        request();
        clock.advance(Duration.ofMillis(10_500)); // осталось 19.5 с
        var ex = assertThrows(OtpException.class, () -> otpService.requestCode(MSISDN));
        assertEquals(OtpService.RequestError.TOO_SOON, ex.getError());
        assertEquals("Too many requests. Try again later.", ex.getMessage());
        assertEquals(20, ex.getRetryAfterSec());
        assertEquals(Instant.parse("2030-01-01T10:00:30Z"), ex.getRetryAfterTime());
    }

    /** TOO_SOON не сбрасывается ни успешной проверкой, ни исчерпанием попыток, ни истечением кода. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("codeLifecycleEnds")
    void tooSoonSurvivesCodeLifecycleEnd(String name, int minResendSec, Consumer<OtpServiceTest> ending, int expectedRetryAfterSec) {
        properties.setMinResendIntervalSec(minResendSec);
        var req = request();
        this.lastRequest = req;
        ending.accept(this);
        var ex = assertThrows(OtpException.class, () -> otpService.requestCode(MSISDN));
        assertEquals(OtpService.RequestError.TOO_SOON, ex.getError());
        assertEquals(expectedRetryAfterSec, ex.getRetryAfterSec());
    }

    private OtpService.RequestResult lastRequest;

    static Stream<Arguments> codeLifecycleEnds() {
        return Stream.of(
                Arguments.of("успешная проверка", 30, (Consumer<OtpServiceTest>) t -> {
                    assertTrue(t.otpService.verifyCode(MSISDN, t.lastRequest.requestId(), t.lastRequest.devDebugCode()).success());
                    t.clock.advance(Duration.ofSeconds(5));
                }, 25),
                Arguments.of("исчерпание попыток", 30, (Consumer<OtpServiceTest>) t -> {
                    for (int i = 0; i < 6; i++) {
                        t.otpService.verifyCode(MSISDN, t.lastRequest.requestId(), wrong(t.lastRequest.devDebugCode()));
                    }
                }, 30),
                Arguments.of("истечение кода", 600, (Consumer<OtpServiceTest>) t -> {
                    t.clock.advance(Duration.ofSeconds(t.properties.getTtlSec() + 1));
                    t.otpService.verifyCode(MSISDN, t.lastRequest.requestId(), t.lastRequest.devDebugCode());
                }, 299));
    }

    @Test
    void dailyLimitHasRetryAfterUntilUtcMidnightAndSurvivesVerification() {
        properties.setDailyLimit(2);
        properties.setMinResendIntervalSec(0);
        var r1 = request();
        otpService.verifyCode(MSISDN, r1.requestId(), r1.devDebugCode()); // успех не должен сбросить счётчик
        request();

        var ex = assertThrows(OtpException.class, () -> otpService.requestCode(MSISDN));
        assertEquals(OtpService.RequestError.DAILY_LIMIT_EXCEEDED, ex.getError());
        assertEquals(14 * 3600, ex.getRetryAfterSec()); // 10:00 -> 00:00 следующего дня
        assertEquals(Instant.parse("2030-01-02T00:00:00Z"), ex.getRetryAfterTime());

        // после полуночи UTC лимит снова доступен
        clock.set(Instant.parse("2030-01-02T00:00:01Z"));
        assertDoesNotThrow(() -> otpService.requestCode(MSISDN));
    }

    @Test
    void rateLimitHasRetryAfterUntilIntervalEnd() {
        properties.setRateLimitCount(2);
        properties.setRateLimitIntervalMin(10);
        properties.setMinResendIntervalSec(0);
        properties.setDailyLimit(0);
        request();
        clock.advance(Duration.ofMinutes(1));
        var r2 = request();
        otpService.verifyCode(MSISDN, r2.requestId(), r2.devDebugCode());
        clock.advance(Duration.ofMinutes(1));

        var ex = assertThrows(OtpException.class, () -> otpService.requestCode(MSISDN));
        assertEquals(OtpService.RequestError.RATE_LIMIT_EXCEEDED, ex.getError());
        assertEquals("Rate limit exceeded. Try again later.", ex.getMessage());
        assertEquals(8 * 60, ex.getRetryAfterSec());
        assertEquals(Instant.parse("2030-01-01T10:10:00Z"), ex.getRetryAfterTime());

        clock.set(Instant.parse("2030-01-01T10:10:00Z"));
        assertDoesNotThrow(() -> otpService.requestCode(MSISDN));
    }

    @Test
    void failedRequestDoesNotIncrementCounters() {
        properties.setDailyLimit(2);
        properties.setMinResendIntervalSec(30);
        request();
        for (int i = 0; i < 5; i++) assertThrows(OtpException.class, () -> otpService.requestCode(MSISDN));
        clock.advance(Duration.ofSeconds(31));
        assertDoesNotThrow(() -> otpService.requestCode(MSISDN)); // второй из двух разрешённых
        clock.advance(Duration.ofSeconds(31));
        assertEquals(OtpService.RequestError.DAILY_LIMIT_EXCEEDED,
                assertThrows(OtpException.class, () -> otpService.requestCode(MSISDN)).getError());
    }

    @Test
    void correctCodeOnLastAllowedAttemptSucceeds() {
        var req = request();
        String bad = wrong(req.devDebugCode());
        for (int i = 0; i < 4; i++) otpService.verifyCode(MSISDN, req.requestId(), bad);
        var ok = otpService.verifyCode(MSISDN, req.requestId(), req.devDebugCode());
        assertTrue(ok.success());
        assertEquals(0, ok.attemptsLeft());
    }

    /**
     * Детерминированная модель гонки: пока verifyCode держит устаревшую копию записи (attempts=0), параллельные
     * догадки успевают исчерпать попытки. Верный код после этого принят быть не должен.
     */
    @Test
    void correctCodeBasedOnStaleReadIsRejectedAfterConcurrentExhaustion() {
        var raceStore = new InMemoryOtpStore(clock) {
            volatile boolean armed;

            @Override
            public java.util.Optional<OtpRecord> get(String msisdn, String requestId) {
                var stale = super.get(msisdn, requestId);
                if (armed) {
                    armed = false;
                    for (int i = 0; i < 5; i++) incrementAttempts(msisdn, requestId, 5);
                }
                return stale;
            }
        };
        var service = new OtpService(raceStore, sender, properties, clock);
        properties.setDevReturnCode(true);
        var req = service.requestCode(MSISDN);

        raceStore.armed = true;
        var r = service.verifyCode(MSISDN, req.requestId(), req.devDebugCode());

        assertFalse(r.success(), "верный код принят после исчерпания попыток параллельными запросами");
        assertEquals(OtpService.Reason.MAX_ATTEMPTS_REACHED, r.reason());
    }

    // ---------- конкурентность ----------

    /** Параллельный перебор: суммарно не более maxAttempts попыток доходит до сравнения, даже если среди них верный код. */
    @Test
    void concurrentGuessesIncludingCorrectOneNeverExceedMaxAttempts() throws Exception {
        properties.setDailyLimit(0);
        for (int round = 0; round < 20; round++) {
            clock.advance(Duration.ofSeconds(31));
            var req = request();
            int threads = 64;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger compared = new AtomicInteger();
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                // верный код есть среди догадок: один из потоков
                String guess = (t == threads / 2) ? req.devDebugCode() : wrong(req.devDebugCode());
                futures.add(pool.submit(() -> {
                    start.await();
                    var r = otpService.verifyCode(MSISDN, req.requestId(), guess);
                    if (r.reason() == OtpService.Reason.WRONG_CODE || r.success()) compared.incrementAndGet();
                    return null;
                }));
            }
            start.countDown();
            for (var f : futures) f.get(30, TimeUnit.SECONDS);
            pool.shutdownNow();
            assertTrue(compared.get() <= 5, "round " + round + ": до сравнения дошло " + compared.get() + " попыток");
        }
    }

    @Test
    void concurrentWrongAttemptsNeverExceedMax() throws Exception {
        var req = request();
        String bad = wrong(req.devDebugCode());
        int threads = 16;
        int perThread = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger wrongCount = new AtomicInteger();
        AtomicInteger blocked = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < perThread; i++) {
                    var r = otpService.verifyCode(MSISDN, req.requestId(), bad);
                    if (r.reason() == OtpService.Reason.WRONG_CODE) wrongCount.incrementAndGet();
                    else if (r.reason() == OtpService.Reason.MAX_ATTEMPTS_REACHED) blocked.incrementAndGet();
                }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(30, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertEquals(5, wrongCount.get(), "WRONG_CODE не должен выдаваться больше maxAttempts раз");
        assertEquals(threads * perThread - 5, blocked.get());
        assertEquals(5, store.get(MSISDN, req.requestId()).orElseThrow().attempts());
    }

    @Test
    void concurrentRequestsRespectDailyLimit() throws Exception {
        properties.setDailyLimit(3);
        properties.setMinResendIntervalSec(0);
        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger ok = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    otpService.requestCode(MSISDN);
                    ok.incrementAndGet();
                } catch (OtpException ignored) {
                }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(30, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertEquals(3, ok.get());
    }

    // ---------- совместимость ----------

    @Test
    void oldConstructorsStillWork() {
        var vr = new OtpService.VerifyResult(true, OtpService.Reason.SUCCESS);
        assertEquals(0, vr.attemptsLeft());
        var rr = new OtpService.RequestResult("id", 30, Instant.EPOCH, "1234");
        assertEquals(0, rr.codeLength());
        assertEquals(0, rr.ttlSec());
        assertEquals(0, rr.maxAttempts());
        var ex = new OtpException("m", OtpService.RequestError.TOO_SOON);
        assertNull(ex.getRetryAfterSec());
        assertNull(ex.getRetryAfterTime());
        assertEquals(OtpService.RequestError.TOO_SOON, ex.getError());
        assertNotNull(new OtpService(store, sender, properties)); // публичный 3-аргументный конструктор
    }

    /** Старая реализация OtpStore (только абстрактные методы) продолжает работать с сервисом. */
    @Test
    void legacyStoreImplementationStillWorks() {
        var legacy = legacyStore();
        properties.setDevReturnCode(true);
        var svc = new OtpService(legacy, sender, properties, clock);
        var req = svc.requestCode(MSISDN);
        assertEquals(OtpService.Reason.WRONG_CODE, svc.verifyCode(MSISDN, req.requestId(), wrong(req.devDebugCode())).reason());
        assertEquals(OtpService.RequestError.TOO_SOON,
                assertThrows(OtpException.class, () -> svc.requestCode(MSISDN)).getError());
        assertTrue(svc.verifyCode(MSISDN, req.requestId(), req.devDebugCode()).success());
    }

    /** Откат при сбое шлюза работает и на старом хранилище (default-метод rollbackSend). */
    @Test
    void legacyStoreRollsBackOnSmsSenderFailure() {
        var legacy = legacyStore();
        properties.setDevReturnCode(true);
        var svc = new OtpService(legacy, sender, properties, clock);
        var first = svc.requestCode(MSISDN);
        clock.advance(Duration.ofSeconds(31));

        doThrow(new IllegalStateException("gateway down")).when(sender).sendSms(anyString(), anyString());
        assertThrows(IllegalStateException.class, () -> svc.requestCode(MSISDN));
        assertEquals(first.requestId(), legacy.getLatestByMsisdn(MSISDN).orElseThrow().requestId());

        doNothing().when(sender).sendSms(anyString(), anyString());
        assertDoesNotThrow(() -> svc.requestCode(MSISDN)); // не TOO_SOON
    }

    private static OtpStore legacyStore() {
        return new OtpStore() {
            private final java.util.Map<String, OtpRecord> map = new java.util.HashMap<>();

            @Override
            public java.util.Optional<OtpRecord> get(String msisdn, String requestId) {
                return java.util.Optional.ofNullable(map.get(msisdn)).filter(r -> r.requestId().equals(requestId));
            }

            @Override
            public void save(OtpRecord record) {
                map.put(record.msisdn(), record);
            }

            @Override
            public void delete(String msisdn, String requestId) {
                map.computeIfPresent(msisdn, (k, v) -> v.requestId().equals(requestId) ? null : v);
            }

            @Override
            public java.util.Optional<OtpRecord> getLatestByMsisdn(String msisdn) {
                return java.util.Optional.ofNullable(map.get(msisdn));
            }
        };
    }

    // ---------- сбой шлюза SMS ----------

    /** Сбой SmsSender: исключение пробрасывается как есть, счётчики и прежний код возвращаются. */
    @Test
    void smsSenderFailureRestoresCountersAndPreviousCode() {
        properties.setDailyLimit(2);
        var first = request();
        clock.advance(Duration.ofSeconds(31));

        doThrow(new IllegalStateException("gateway down")).when(sender).sendSms(anyString(), anyString());
        var ex = assertThrows(IllegalStateException.class, () -> otpService.requestCode(MSISDN));
        assertEquals("gateway down", ex.getMessage());

        // прежний код жив: новый (недоставленный) его не инвалидировал
        assertTrue(store.get(MSISDN, first.requestId()).isPresent());
        // счётчики возвращены: повторный запрос не упирается в TOO_SOON, а дневной лимит списан только за первую отправку
        doNothing().when(sender).sendSms(anyString(), anyString());
        var second = assertDoesNotThrow(() -> otpService.requestCode(MSISDN));
        assertNotEquals(first.requestId(), second.requestId());
        clock.advance(Duration.ofSeconds(31));
        assertEquals(OtpService.RequestError.DAILY_LIMIT_EXCEEDED,
                assertThrows(OtpException.class, () -> otpService.requestCode(MSISDN)).getError());
    }

    @Test
    void smsSenderFailureOnFirstRequestLeavesNoTraces() {
        doThrow(new IllegalStateException("gateway down")).when(sender).sendSms(anyString(), anyString());
        assertThrows(IllegalStateException.class, () -> otpService.requestCode(MSISDN));
        assertTrue(store.getLatestByMsisdn(MSISDN).isEmpty());
        assertTrue(store.getSendCounters(MSISDN).isEmpty());

        doNothing().when(sender).sendSms(anyString(), anyString());
        assertDoesNotThrow(() -> otpService.requestCode(MSISDN)); // не TOO_SOON
    }
}
