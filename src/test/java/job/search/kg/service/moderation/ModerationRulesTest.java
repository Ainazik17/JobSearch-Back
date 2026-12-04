package job.search.kg.service.moderation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ModerationRulesTest {

    @Test
    void fraudWords() {
        assertTrue(ModerationRules.fraudWords("Требуется курьер. Нужна предоплата за форму 2000 сом").contains("предоплата"));
        assertFalse(ModerationRules.fraudWords("Оплата за обучение 1500 сом").isEmpty());
        assertFalse(ModerationRules.fraudWords("Лёгкий заработок без вложений").isEmpty());
        assertTrue(ModerationRules.fraudWords("Повар на кухню, график 5/2, зарплата 40 000").isEmpty());
        assertTrue(ModerationRules.fraudWords(null).isEmpty());
    }

    @Test
    void links() {
        assertEquals(1, ModerationRules.links("Пишите в t.me/rabota_kg").size());
        assertTrue(ModerationRules.links("Звоните 0700 123 456").isEmpty());
    }

    @Test
    void salaryAnomalies() {
        assertTrue(ModerationRules.vacancySalaryAnomaly(null, null, "от 500 000 сом"));
        assertTrue(ModerationRules.vacancySalaryAnomaly(450_000, null, null));
        assertFalse(ModerationRules.vacancySalaryAnomaly(30_000, 40_000, "от 30 000 до 40 000 сом"));
        assertTrue(ModerationRules.gigPayAnomaly(6_000, "HOUR"));
        assertFalse(ModerationRules.gigPayAnomaly(1_500, "TOTAL"));
    }

    @Test
    void normalizeForDuplicates() {
        assertEquals(ModerationRules.normalizeTitle("Повар!!  на кухню"), ModerationRules.normalizeTitle("повар на кухню"));
        assertEquals("700123456", ModerationRules.phoneKey("+996 700 123 456"));
        assertEquals("700123456", ModerationRules.phoneKey("0700123456"));
    }
}
