package io.github.egorko.otpstarter;

import io.github.egorko.otpstarter.mock.InMemoryOtpStore;
import io.github.egorko.otpstarter.properties.OtpProperties;
import io.github.egorko.otpstarter.service.OtpService;
import io.github.egorko.otpstarter.service.OtpStore;
import io.github.egorko.otpstarter.service.SmsSender;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.*;

class OtpAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(OtpAutoConfiguration.class));

    @Test
    void createsDefaultBeansAndBindsProperties() {
        runner.withPropertyValues(
                "otp.phone-mask=968xxxxxxxx",
                "otp.code-length=4",
                "otp.ttl-sec=120",
                "otp.max-attempts=3",
                "otp.min-resend-interval-sec=15",
                "otp.daily-limit=7").run(ctx -> {
            assertNotNull(ctx.getBean(OtpService.class));
            assertInstanceOf(InMemoryOtpStore.class, ctx.getBean(OtpStore.class));
            var p = ctx.getBean(OtpProperties.class);
            assertEquals("968xxxxxxxx", p.getPhoneMask());
            assertEquals(4, p.getCodeLength());
            assertEquals(120, p.getTtlSec());
            assertEquals(3, p.getMaxAttempts());
            assertEquals(15, p.getMinResendIntervalSec());
            assertEquals(7, p.getDailyLimit());
            // без своих настроек опасные умолчания не включаются
            assertFalse(p.isDevReturnCode());
        });
    }

    @Test
    void defaultsAreSafeWithoutAnyProperties() {
        runner.run(ctx -> assertFalse(ctx.getBean(OtpProperties.class).isDevReturnCode()));
    }

    @Test
    void customStoreAndSenderBackOffTheDefaults() {
        runner.withBean(OtpStore.class, () -> new InMemoryOtpStore() {})
                .withBean(SmsSender.class, () -> (msisdn, code) -> { })
                .run(ctx -> {
                    assertEquals(1, ctx.getBeansOfType(OtpStore.class).size());
                    assertEquals(1, ctx.getBeansOfType(SmsSender.class).size());
                    assertNotNull(ctx.getBean(OtpService.class));
                });
    }
}
