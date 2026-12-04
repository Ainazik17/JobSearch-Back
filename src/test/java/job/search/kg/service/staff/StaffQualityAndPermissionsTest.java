package job.search.kg.service.staff;

import job.search.kg.entity.Admin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StaffQualityAndPermissionsTest {

    @Test
    void qualityWeightsAvailableParts() {
        // 10 созданных, 1 ошибка, 0 жалоб, оценка 5, вовремя 100% → (40*0.9 + 10*1 + 30*1 + 20*1) / 100 = 96
        assertEquals(96, StaffStatsService.quality(10, 1, 0, 5.0, 3, 1.0).score());
        // только поддержка: оценка 4 из 5, вовремя 50% → (30*0.8 + 20*0.5) / 50 = 68
        assertEquals(68, StaffStatsService.quality(0, 0, 0, 4.0, 2, 0.5).score());
        // нет данных
        assertNull(StaffStatsService.quality(0, 0, 0, Double.NaN, 0, Double.NaN).score());
        // ошибок больше, чем создано — точность не уходит в минус
        assertEquals(20, StaffStatsService.quality(2, 5, 0, Double.NaN, 0, Double.NaN).score());
    }

    @Test
    void grantablePermissionsAddOnTopOfRole() {
        Admin op = Admin.builder().id(1L).role(Admin.AdminRole.OPERATOR).isActive(true).build();
        assertFalse(StaffAccess.has(op, "finance.view"));
        op.setExtraPermissions("finance.view,finance,export,settings");
        assertTrue(StaffAccess.has(op, "finance.view"));
        // деньги, выгрузки и настройки через доп. права не выдаются
        assertFalse(StaffAccess.has(op, "finance"));
        assertFalse(StaffAccess.has(op, "export"));
        assertFalse(StaffAccess.has(op, "settings"));
        Admin admin = Admin.builder().id(2L).role(Admin.AdminRole.ADMIN).isActive(true).build();
        assertTrue(StaffAccess.has(admin, "finance.view"));
        assertTrue(StaffAccess.has(admin, "settings"));
    }
}
