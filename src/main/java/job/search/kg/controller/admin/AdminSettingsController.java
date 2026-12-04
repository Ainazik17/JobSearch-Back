package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.service.settings.AppSettings;
import job.search.kg.service.staff.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Настройки платформы (ТЗ, п. 14) — только администратор; изменения — в журнале действий */
@RestController
@RequestMapping("/api/admin/ops/settings")
@RequiredArgsConstructor
@Tag(name = "Admin Ops: настройки")
public class AdminSettingsController {

    private final StaffAccess access;
    private final AppSettings settings;

    @GetMapping
    public List<AppSettings.Item> list(Authentication auth) {
        StaffAccess.require(access.current(auth), "settings");
        return settings.list();
    }

    @PutMapping
    @Operation(summary = "Изменить настройки: {ключ: значение}; пустое значение — вернуть по умолчанию")
    public List<AppSettings.Item> update(@RequestBody Map<String, String> values, Authentication auth) {
        return settings.update(values, access.current(auth));
    }
}
