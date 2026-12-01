package io.github.egorko.otpstarter.service;

import java.time.Instant;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Интерфейс хранилища для OTP записей.
 * <p>
 * Хранилище держит две независимые вещи: текущую запись с кодом (на номер активен один код)
 * и счётчики отправок ({@link SendCounters}), которые не должны сбрасываться при удалении кода.
 * Методы, помеченные как {@code default}, имеют реализацию для обратной совместимости со старыми
 * реализациями интерфейса (она неатомарна, а счётчики отправок по ней живут внутри записи с кодом
 * и теряются при её удалении); промышленная реализация должна переопределять их атомарно и хранить
 * счётчики отдельно от кода.
 */
public interface OtpStore {
    /**
     * Запись о сгенерированном OTP коде.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     * @param code сгенерированный код
     * @param createdAt время создания
     * @param expiresAt время истечения срока действия
     * @param attempts количество совершенных попыток ввода
     * @param lastSentAt время последней отправки
     * @param sentCountToday количество отправленных кодов за текущие сутки
     * @param intervalStartAt время начала текущего интервала ограничения
     * @param sentCountInInterval количество отправленных кодов в текущем интервале
     */
    record OtpRecord(String msisdn, String requestId, String code, Instant createdAt, Instant expiresAt,
                     int attempts, Instant lastSentAt, int sentCountToday,
                     Instant intervalStartAt, int sentCountInInterval) {}

    /**
     * Счётчики отправок кода на номер. Живут независимо от записи с кодом.
     *
     * @param lastSentAt время последней отправки
     * @param sentCountToday количество отправок за текущие сутки (UTC)
     * @param intervalStartAt начало текущего интервала ограничения
     * @param sentCountInInterval количество отправок в текущем интервале
     */
    record SendCounters(Instant lastSentAt, int sentCountToday, Instant intervalStartAt, int sentCountInInterval) {}

    /**
     * Результат атомарного увеличения счётчика неверных попыток.
     *
     * @param counted true, если попытка засчитана; false, если лимит уже исчерпан и счётчик не менялся
     * @param record актуальная запись после операции
     */
    record AttemptResult(boolean counted, OtpRecord record) {}

    /**
     * Получить запись по номеру телефона и идентификатору запроса.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     * @return {@link Optional} с найденной записью или пусто, если не найдена
     */
    Optional<OtpRecord> get(String msisdn, String requestId);

    /**
     * Сохранить или обновить запись.
     *
     * @param record запись для сохранения
     */
    void save(OtpRecord record);

    /**
     * Удалить запись с кодом. Счётчики отправок не затрагиваются (если хранилище их держит отдельно).
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     */
    void delete(String msisdn, String requestId);

    /**
     * Получить последнюю запись по msisdn (для проверки интервалов/лимитов), если есть активная.
     *
     * @param msisdn номер телефона
     * @return {@link Optional} с последней записью
     */
    Optional<OtpRecord> getLatestByMsisdn(String msisdn);

    /**
     * Получить последнюю активную запись по msisdn.
     *
     * @param msisdn номер телефона
     * @return {@link Optional} с записью
     */
    default Optional<OtpRecord> get(String msisdn) {
        return getLatestByMsisdn(msisdn);
    }

    /**
     * Удалить последнюю активную запись по msisdn.
     *
     * @param msisdn номер телефона
     */
    default void delete(String msisdn) {
        getLatestByMsisdn(msisdn).ifPresent(rec -> delete(msisdn, rec.requestId()));
    }

    /**
     * Текущие счётчики отправок для номера.
     * По умолчанию восстанавливаются из последней записи (для старых реализаций).
     *
     * @param msisdn номер телефона
     * @return счётчики или пусто, если отправок ещё не было
     */
    default Optional<SendCounters> getSendCounters(String msisdn) {
        return getLatestByMsisdn(msisdn).map(r ->
                new SendCounters(r.lastSentAt(), r.sentCountToday(), r.intervalStartAt(), r.sentCountInInterval()));
    }

    /**
     * Атомарно обновить счётчики отправок: прочитать, применить {@code updater}, сохранить.
     * {@code updater} получает {@code null}, если счётчиков ещё нет, и может бросить исключение
     * (например, при превышении лимита) - тогда счётчики не меняются. Функция должна быть быстрой
     * и без побочных эффектов. Реализация по умолчанию неатомарна и ничего не сохраняет:
     * счётчики попадают в хранилище через запись с кодом ({@link #replaceCode(OtpRecord)}).
     *
     * @param msisdn номер телефона
     * @param updater функция преобразования счётчиков
     * @return новые счётчики
     */
    default SendCounters updateSendCounters(String msisdn, UnaryOperator<SendCounters> updater) {
        return updater.apply(getSendCounters(msisdn).orElse(null));
    }

    /**
     * Сохранить новую запись с кодом, инвалидировав все прежние коды этого номера.
     * По умолчанию удаляет последнюю запись и сохраняет новую.
     *
     * @param record новая запись
     */
    default void replaceCode(OtpRecord record) {
        getLatestByMsisdn(record.msisdn()).ifPresent(old -> {
            if (!old.requestId().equals(record.requestId())) {
                delete(record.msisdn(), old.requestId());
            }
        });
        save(record);
    }

    /**
     * Откатить результат неудавшейся отправки: вернуть счётчики и код, какими они были до запроса.
     * Вызывается {@link OtpService#requestCode(String)}, если {@link SmsSender} бросил исключение.
     * Откат условный: код возвращается только если текущий код номера всё ещё {@code sentRequestId},
     * счётчики - только если они равны {@code sentCounters}; если параллельный запрос уже что-то изменил,
     * его данные не затираются.
     * <p>
     * Реализация по умолчанию неатомарна и рассчитана на старые хранилища, где счётчики живут внутри записи
     * с кодом: возвращает прежнюю запись (или удаляет новую, если прежней не было).
     *
     * @param msisdn номер телефона
     * @param previousCounters счётчики до запроса ({@code null}, если их не было)
     * @param sentCounters счётчики, записанные этим запросом
     * @param previousCode запись с кодом до запроса ({@code null}, если её не было)
     * @param sentRequestId идентификатор запроса, чей код был записан и не доставлен
     */
    default void rollbackSend(String msisdn, SendCounters previousCounters, SendCounters sentCounters,
                              OtpRecord previousCode, String sentRequestId) {
        getLatestByMsisdn(msisdn)
                .filter(cur -> cur.requestId().equals(sentRequestId))
                .ifPresent(cur -> {
                    if (previousCode != null) {
                        replaceCode(previousCode);
                    } else {
                        delete(msisdn, sentRequestId);
                    }
                });
    }

    /**
     * Атомарно увеличить счётчик неверных попыток, но не выше {@code maxAttempts}.
     * Запись не удаляется.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     * @param maxAttempts лимит попыток
     * @return результат или пусто, если записи нет. Реализация по умолчанию неатомарна.
     */
    default Optional<AttemptResult> incrementAttempts(String msisdn, String requestId, int maxAttempts) {
        return get(msisdn, requestId).map(rec -> {
            if (rec.attempts() >= maxAttempts) {
                return new AttemptResult(false, rec);
            }
            var updated = new OtpRecord(rec.msisdn(), rec.requestId(), rec.code(), rec.createdAt(), rec.expiresAt(),
                    rec.attempts() + 1, rec.lastSentAt(), rec.sentCountToday(),
                    rec.intervalStartAt(), rec.sentCountInInterval());
            save(updated);
            return new AttemptResult(true, updated);
        });
    }

    /**
     * Атомарно израсходовать (удалить) запись после успешной проверки.
     *
     * @param msisdn номер телефона
     * @param requestId идентификатор запроса
     * @return true, если запись существовала и удалена этим вызовом. Реализация по умолчанию неатомарна.
     */
    default boolean consume(String msisdn, String requestId) {
        if (get(msisdn, requestId).isEmpty()) {
            return false;
        }
        delete(msisdn, requestId);
        return true;
    }
}
