package io.github.egorko.otpstarter.models;

import io.github.egorko.otpstarter.exception.OtpException;
import io.github.egorko.otpstarter.service.OtpService;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class DtoTest {

    @Test
    void requestResponseFromResultCarriesCodeParameters() {
        var at = Instant.parse("2030-01-01T10:00:30Z");
        var dto = OtpRequestResponseDto.from(new OtpService.RequestResult("rid", 30, at, null, 4, 300, 5));
        assertEquals("rid", dto.requestId());
        assertEquals(30, dto.retryAfterSec());
        assertEquals(at, dto.retryAfterTime());
        assertEquals(4, dto.codeLength());
        assertEquals(300, dto.ttlSec());
        assertEquals(5, dto.maxAttempts());
        assertNull(dto.errorMessage());
    }

    @Test
    void sendErrorFromExceptionCarriesRetryAfter() {
        var at = Instant.parse("2030-01-02T00:00:00Z");
        var dto = OtpRequestResponseDto.sendError(
                new OtpException("later", OtpService.RequestError.DAILY_LIMIT_EXCEEDED, 120, at));
        assertEquals("later", dto.errorMessage());
        assertEquals(120, dto.retryAfterSec());
        assertEquals(at, dto.retryAfterTime());
        assertNull(dto.requestId());
        // исключение старого вида: времени повтора нет
        var legacy = OtpRequestResponseDto.sendError(new OtpException("x", OtpService.RequestError.TOO_SOON));
        assertEquals(0, legacy.retryAfterSec());
        assertNull(legacy.retryAfterTime());
    }

    @Test
    void oldDtoConstructorAndFactoryStillWork() {
        var dto = new OtpRequestResponseDto("r", 1, null, null, "123");
        assertEquals(0, dto.codeLength());
        assertEquals("err", OtpRequestResponseDto.sendError("err").errorMessage());
    }

    @Test
    void verifyResponseFromResult() {
        var dto = OtpVerifyResponseDto.from(new OtpService.VerifyResult(false, OtpService.Reason.WRONG_CODE, 2));
        assertFalse(dto.success());
        assertEquals(OtpService.Reason.WRONG_CODE, dto.reason());
        assertEquals(2, dto.attemptsLeft());
    }
}
