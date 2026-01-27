package ru.sifox.common.auth.otp.otpstarter.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "otp")
@Getter
@Setter
public class OtpProperties {
    private String phoneMask = "7xxxxxxxxxx";
    private int codeLength = 6;
    private int ttlSec = 300;
    private int maxAttempts = 5;
    private int minResendIntervalSec = 30;
    private int dailyLimit = 5;
    private boolean devReturnCode = false;
    private boolean requestIdRequired = true;
}
