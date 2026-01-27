package ru.sifox.common.auth.otp.otpstarter.service;

public interface SmsSender {
    void sendSms(String msisdn, String smsText);
}
