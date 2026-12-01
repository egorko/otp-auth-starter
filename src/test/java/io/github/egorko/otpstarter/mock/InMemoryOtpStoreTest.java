package io.github.egorko.otpstarter.mock;

import io.github.egorko.otpstarter.service.OtpStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class InMemoryOtpStoreTest {

    private static class TestClock extends Clock {
        Instant now = Instant.parse("2030-01-01T10:00:00Z");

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

    private static OtpStore.OtpRecord rec(Instant now, String id) {
        return new OtpStore.OtpRecord("79001112233", id, "123456", now, now.plusSeconds(300), 0, now, 1, now, 1);
    }

    @Test
    void countersLiveIndependentlyOfCodeRecord() {
        var clock = new TestClock();
        var store = new InMemoryOtpStore(clock);
        store.updateSendCounters("79001112233", c -> new OtpStore.SendCounters(clock.now, 1, clock.now, 1));
        store.replaceCode(rec(clock.now, "a"));
        store.delete("79001112233", "a");
        assertTrue(store.get("79001112233", "a").isEmpty());
        assertTrue(store.getSendCounters("79001112233").isPresent());
    }

    @Test
    void staleRecordsAndCountersArePurged() {
        var clock = new TestClock();
        var store = new InMemoryOtpStore(clock);
        store.updateSendCounters("79001112233", c -> new OtpStore.SendCounters(clock.now, 1, clock.now, 1));
        store.replaceCode(rec(clock.now, "a"));

        clock.now = clock.now.plus(Duration.ofHours(25));
        assertTrue(store.getLatestByMsisdn("79001112233").isEmpty());
        assertTrue(store.getSendCounters("79001112233").isEmpty());

        // обращение к хранилищу запускает физическую чистку; новые данные при этом целы
        store.replaceCode(rec(clock.now, "b"));
        assertEquals("b", store.getLatestByMsisdn("79001112233").orElseThrow().requestId());
        assertTrue(store.getSendCounters("79001112233").isEmpty());
    }

    @Test
    void expiredRecordIsKeptForGracePeriod() {
        var clock = new TestClock();
        var store = new InMemoryOtpStore(clock);
        store.replaceCode(rec(clock.now, "a"));
        clock.now = clock.now.plusSeconds(301 + 1800);
        assertTrue(store.get("79001112233", "a").isPresent());
        clock.now = clock.now.plus(Duration.ofHours(1));
        assertTrue(store.get("79001112233", "a").isEmpty());
    }

    @Test
    void updaterExceptionLeavesCountersUnchanged() {
        var clock = new TestClock();
        var store = new InMemoryOtpStore(clock);
        var c0 = new OtpStore.SendCounters(clock.now, 1, clock.now, 1);
        store.updateSendCounters("m", c -> c0);
        assertThrows(IllegalStateException.class, () -> store.updateSendCounters("m", c -> {
            throw new IllegalStateException();
        }));
        assertEquals(c0, store.getSendCounters("m").orElseThrow());
    }

    @Test
    void incrementAttemptsIsCappedAndConsumeIsOneShot() {
        var clock = new TestClock();
        var store = new InMemoryOtpStore(clock);
        store.replaceCode(rec(clock.now, "a"));
        for (int i = 1; i <= 3; i++) {
            var r = store.incrementAttempts("79001112233", "a", 3).orElseThrow();
            assertTrue(r.counted());
            assertEquals(i, r.record().attempts());
        }
        var capped = store.incrementAttempts("79001112233", "a", 3).orElseThrow();
        assertFalse(capped.counted());
        assertEquals(3, capped.record().attempts());
        assertTrue(store.incrementAttempts("79001112233", "zzz", 3).isEmpty());

        assertTrue(store.consume("79001112233", "a"));
        assertFalse(store.consume("79001112233", "a"));
    }
}
