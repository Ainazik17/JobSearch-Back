package job.search.kg.payment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Поле fields.senderData для сервисов averspay-elqr и averspay-elqr-mbank (требование МПЦ с 27.11.2026).
 * Отправитель при выводе — WORK KG (юрлицо/ИП), поэтому формат юрлица:
 * Тип,Сокращённое наименование,Полное наименование,ИНН — через запятую без пробелов,
 * служебные символы (\ , ') экранируются обратным слэшем, как в примерах МПЦ.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SenderData {

    private static final Set<String> ELQR_SERVICES = Set.of("averspay-elqr", "averspay-elqr-mbank");
    private static final Set<String> ORG_TYPES = Set.of("ИП", "ОсОО", "Другое");

    private final FinikWConfig config;

    public static boolean isRequiredFor(String serviceId) {
        return serviceId != null && ELQR_SERVICES.contains(serviceId);
    }

    /**
     * Добавляет senderData в fields, если сервис из списка МПЦ.
     * Пока реквизиты (в первую очередь ИНН) не заданы, вывод идёт как раньше — без senderData,
     * с предупреждением в логе: Finik сейчас принимает такие запросы. Как только реквизиты заданы,
     * поле отправляется автоматически.
     */
    public void putIfRequired(String serviceId, Map<String, Object> fields) {
        if (!isRequiredFor(serviceId)) return;
        try {
            fields.put("senderData", build());
        } catch (IllegalStateException e) {
            log.warn("[senderData] не отправлен для {}: {}. Задайте FINIK_SENDER_TYPE/SHORT_NAME/FULL_NAME/INN, " +
                    "иначе вывод остановится, когда Finik начнёт требовать поле", serviceId, e.getMessage());
        }
    }

    public String build() {
        FinikWConfig.Sender s = config.getSender();
        if (s == null || isBlank(s.getType()) || isBlank(s.getShortName())
                || isBlank(s.getFullName()) || isBlank(s.getInn())) {
            throw new IllegalStateException(
                    "senderData не настроен: задайте finik-withdraw.sender.{type,short-name,full-name,inn}");
        }
        if (!ORG_TYPES.contains(s.getType().trim())) {
            throw new IllegalStateException("finik-withdraw.sender.type должен быть ИП, ОсОО или Другое");
        }
        return format(s.getType(), s.getShortName(), s.getFullName(), s.getInn());
    }

    static String format(String type, String shortName, String fullName, String inn) {
        return Stream.of(type, shortName, fullName, inn)
                .map(v -> escape(v.trim()))
                .collect(Collectors.joining(","));
    }

    static String escape(String v) {
        return v.replace("\\", "\\\\").replace(",", "\\,").replace("'", "\\'");
    }

    private static boolean isBlank(String v) {
        return v == null || v.isBlank();
    }
}
