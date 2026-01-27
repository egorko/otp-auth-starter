package ru.sifox.common.auth.otp.otpstarter.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import ru.sifox.common.auth.otp.otpstarter.properties.OtpProperties;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class OtpServiceTest {

    private OtpService otpService;
    private OtpProperties properties;
    private OtpStore store;
    private SmsSender sender;

    @BeforeEach
    void setUp() {
        store = Mockito.mock(OtpStore.class);
        sender = Mockito.mock(SmsSender.class);
        properties = new OtpProperties();
        otpService = new OtpService(store, sender, properties);
    }

    @Test
    void shouldValidateMsisdnCorrectly() {
        properties.setPhoneMask("7xxxxxxxxxx");
        
        // Valid
        otpService.requestCode("79001112233");
        
        // Invalid prefix
        var ex1 = assertThrows(IllegalArgumentException.class, () -> otpService.requestCode("89001112233"));
        assertEquals("Invalid phone number format. Must start with 7 and have length 11", ex1.getMessage());

        // Invalid length
        var ex2 = assertThrows(IllegalArgumentException.class, () -> otpService.requestCode("790011122"));
        assertEquals("Invalid phone number format. Must start with 7 and have length 11", ex2.getMessage());
    }

    @Test
    void shouldValidateWithDifferentMask() {
        properties.setPhoneMask("375xxxxxxxxx");
        
        // Valid
        otpService.requestCode("375291234567");
        
        // Invalid
        var ex = assertThrows(IllegalArgumentException.class, () -> otpService.requestCode("37529123"));
        assertEquals("Invalid phone number format. Must start with 375 and have length 12", ex.getMessage());
    }

    @Test
    void shouldVerifyWithoutRequestId() {
        properties.setPhoneMask("7xxxxxxxxxx");
        properties.setRequestIdRequired(false);
        String msisdn = "79001112233";
        String code = "123456";
        String requestId = "uuid-123";

        var record = new OtpStore.OtpRecord(
                msisdn, requestId, code, Instant.now(), Instant.now().plusSeconds(60),
                0, Instant.now(), 1
        );

        when(store.getLatestByMsisdn(msisdn)).thenReturn(Optional.of(record));
        when(store.get(msisdn)).thenCallRealMethod();

        var result = otpService.verifyCode(msisdn, null, code);

        assertTrue(result.success());
        verify(store).delete(msisdn, requestId);
    }

    @Test
    void shouldFailWhenRequestIdIsRequiredButMissing() {
        properties.setPhoneMask("7xxxxxxxxxx");
        properties.setRequestIdRequired(true);
        String msisdn = "79001112233";
        String code = "123456";

        var ex = assertThrows(IllegalArgumentException.class, () -> otpService.verifyCode(msisdn, null, code));
        assertEquals("requestId is required", ex.getMessage());
    }
}
