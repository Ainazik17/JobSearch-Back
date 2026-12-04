package job.search.kg.service.settings;

import job.search.kg.entity.Admin;
import job.search.kg.entity.AppSetting;
import job.search.kg.repo.AppSettingRepository;
import job.search.kg.service.staff.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.access.AccessDeniedException;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AppSettingsTest {

    private final AppSettingRepository repo = mock(AppSettingRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final MockEnvironment env = new MockEnvironment().withProperty("bonus.withdraw.review-amount-som", "700");
    private final AppSettings settings = new AppSettings(repo, audit, env);
    private final Map<String, AppSetting> store = new HashMap<>();
    private final Admin admin = Admin.builder().id(1L).role(Admin.AdminRole.ADMIN).isActive(true).build();
    private final Admin senior = Admin.builder().id(2L).role(Admin.AdminRole.SENIOR_OPERATOR).isActive(true).build();

    @BeforeEach
    void setUp() {
        when(repo.findAll()).thenAnswer(i -> new ArrayList<>(store.values()));
        when(repo.findById(anyString())).thenAnswer(i -> Optional.ofNullable(store.get(i.<String>getArgument(0))));
        when(repo.save(any())).thenAnswer(i -> {
            AppSetting s = i.getArgument(0);
            store.put(s.getKey(), s);
            return s;
        });
        doAnswer(i -> store.remove(i.<String>getArgument(0))).when(repo).deleteById(anyString());
    }

    @Test
    void defaultsFromConfigThenOverride() {
        assertEquals(700, settings.getInt("bonus.withdraw.review-amount-som")); // из конфигурации
        assertEquals(30, settings.getInt("ops.vacancy-days"));                  // из описания
        settings.update(Map.of("bonus.withdraw.review-amount-som", "1000"), admin);
        assertEquals(1000, settings.getInt("bonus.withdraw.review-amount-som"));
        verify(audit).log(eq(admin), eq("SETTINGS_UPDATE"), eq("SETTINGS"), isNull(), anyString(), contains("700 → 1000"));
        settings.update(Map.of("bonus.withdraw.review-amount-som", ""), admin); // вернуть по умолчанию
        assertEquals(700, settings.getInt("bonus.withdraw.review-amount-som"));
    }

    @Test
    void validatesRangesTypesAndRole() {
        assertThrows(IllegalArgumentException.class, () -> settings.update(Map.of("ops.vacancy-days", "0"), admin));
        assertThrows(IllegalArgumentException.class, () -> settings.update(Map.of("ops.vacancy-days", "abc"), admin));
        assertThrows(IllegalArgumentException.class, () -> settings.update(Map.of("moderation.auto-scan", "maybe"), admin));
        assertThrows(IllegalArgumentException.class, () -> settings.update(Map.of("unknown.key", "1"), admin));
        assertThrows(AccessDeniedException.class, () -> settings.update(Map.of("ops.vacancy-days", "10"), senior));
        settings.update(Map.of("support.telegram-username", "@work_kg_support"), admin);
        assertEquals("work_kg_support", settings.getText("support.telegram-username"));
    }
}
