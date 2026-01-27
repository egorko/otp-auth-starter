package io.github.egorko.otpstarter.mock;

import org.springframework.stereotype.Component;
import io.github.egorko.otpstarter.service.OtpStore;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Реализация {@link OtpStore} в памяти для тестирования и разработки.
 */
@Component
public class InMemoryOtpStore implements OtpStore {
    private final Map<String, OtpRecord> byKey = new ConcurrentHashMap<>();
    private final Map<String, OtpRecord> latestByMsisdn = new ConcurrentHashMap<>();

    /**
     * Конструктор по умолчанию.
     */
    public InMemoryOtpStore() {
    }

    /**
     * Формирует ключ для хранения в {@link Map}.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     * @return строковый ключ
     */
    private String key(String msisdn, String requestId) {
        return msisdn + "::" + requestId;
    }

    @Override
    public Optional<OtpRecord> get(String msisdn, String requestId) {
        return Optional.ofNullable(byKey.get(key(msisdn, requestId)));
    }

    @Override
    public void save(OtpRecord record) {
        byKey.put(key(record.msisdn(), record.requestId()), record);
        latestByMsisdn.put(record.msisdn(), record);
    }

    @Override
    public void delete(String msisdn, String requestId) {
        byKey.remove(key(msisdn, requestId));
        // если latest указывает на эту запись, убираем
        latestByMsisdn.compute(msisdn, (m, rec) -> {
            if (rec == null) return null;
            if (rec.requestId().equals(requestId)) return null;
            return rec;
        });
    }

    @Override
    public Optional<OtpRecord> getLatestByMsisdn(String msisdn) {
        return Optional.ofNullable(latestByMsisdn.get(msisdn));
    }
}
