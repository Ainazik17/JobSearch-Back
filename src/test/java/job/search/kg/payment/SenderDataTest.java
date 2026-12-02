package job.search.kg.payment;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SenderDataTest {

    private SenderData senderData(String type, String shortName, String fullName, String inn) {
        FinikWConfig cfg = new FinikWConfig();
        cfg.getSender().setType(type);
        cfg.getSender().setShortName(shortName);
        cfg.getSender().setFullName(fullName);
        cfg.getSender().setInn(inn);
        return new SenderData(cfg);
    }

    @Test
    void formatsLegalEntityLikeMpcExample() {
        assertEquals("ИП,Асанов А,ИП Асанов Асан Асанович,21201200022112",
                senderData("ИП", "Асанов А", "ИП Асанов Асан Асанович", "21201200022112").build());
    }

    @Test
    void escapesCommasAndApostrophes() {
        assertEquals("ОсОО,Рога\\, Копыта,ОсОО \"Рога\\, Копыта\",01201200022112",
                SenderData.format("ОсОО", "Рога, Копыта", "ОсОО \"Рога, Копыта\"", "01201200022112"));
        assertEquals("Другое,Яблоко у дома,ЗАО бренд \\'Яблоко\\',01201200022112",
                SenderData.format("Другое", "Яблоко у дома", "ЗАО бренд 'Яблоко'", "01201200022112"));
    }

    @Test
    void addedOnlyForElqrServices() {
        SenderData sd = senderData("ОсОО", "WORK KG", "ОсОО WORK KG", "123");
        Map<String, Object> mbank = new HashMap<>();
        sd.putIfRequired("averspay-elqr-mbank", mbank);
        assertEquals("ОсОО,WORK KG,ОсОО WORK KG,123", mbank.get("senderData"));

        Map<String, Object> other = new HashMap<>();
        sd.putIfRequired("cec5df87-daa0-475d-8aca-e68b9b253ad2", other);
        assertFalse(other.containsKey("senderData"));
    }

    @Test
    void withoutRequisitesWithdrawalGoesAsBefore() {
        Map<String, Object> fields = new HashMap<>();
        senderData("ИП", "Бегимбай уулу Т.", "ИП Тынчтык Бегимбай уулу", null).putIfRequired("averspay-elqr-mbank", fields);
        assertFalse(fields.containsKey("senderData"));
        senderData(null, null, null, null).putIfRequired("averspay-elqr", fields);
        assertFalse(fields.containsKey("senderData"));
    }

    @Test
    void failsLoudlyWhenNotConfigured() {
        assertThrows(IllegalStateException.class, () -> senderData(null, null, null, null).build());
        assertThrows(IllegalStateException.class, () -> senderData("ООО", "a", "b", "1").build());
    }
}
