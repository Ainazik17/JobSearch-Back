package job.search.kg.service.staff;

import job.search.kg.dto.staff.StaffDtos.*;
import job.search.kg.entity.Admin;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.repo.AdminAuditRepository;
import job.search.kg.repo.AdminRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StaffServiceTest {

    private final AdminRepository admins = mock(AdminRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final StaffService service = new StaffService(admins, mock(AdminAuditRepository.class), audit, mock(PasswordEncoder.class));

    private static Admin admin(long id, Admin.AdminRole role) {
        return Admin.builder().id(id).email("a" + id + "@x.kg").name("A" + id).role(role).isActive(true).build();
    }

    @Test
    void onlyAdminManagesStaff() {
        Admin op = admin(2, Admin.AdminRole.OPERATOR);
        Admin senior = admin(3, Admin.AdminRole.SENIOR_OPERATOR);
        var req = new CreateStaffRequest("new@x.kg", "Новый", "password123", Admin.AdminRole.OPERATOR);
        assertThrows(AccessDeniedException.class, () -> service.create(req, op));
        assertThrows(AccessDeniedException.class, () -> service.create(req, senior));
        when(admins.findByEmail("new@x.kg")).thenReturn(Optional.empty());
        assertEquals(Admin.AdminRole.OPERATOR, service.create(req, admin(1, Admin.AdminRole.ADMIN)).role());
        verify(audit).log(any(), eq("STAFF_CREATE"), eq("STAFF"), any(), contains("new@x.kg"));
    }

    @Test
    void cannotRemoveLastAdmin() {
        Admin me = admin(1, Admin.AdminRole.ADMIN);
        Admin other = admin(5, Admin.AdminRole.ADMIN);
        when(admins.findById(5L)).thenReturn(Optional.of(other));
        when(admins.findAll()).thenReturn(List.of(other));
        assertThrows(ConflictException.class, () -> service.setBlocked(5L, true, "увольнение", me));
        assertThrows(ConflictException.class, () -> service.update(5L, new UpdateStaffRequest(null, Admin.AdminRole.OPERATOR, null), me));
    }

    @Test
    void cannotBlockSelfAndReasonRequired() {
        Admin me = admin(1, Admin.AdminRole.ADMIN);
        when(admins.findById(1L)).thenReturn(Optional.of(me));
        assertThrows(ConflictException.class, () -> service.setBlocked(1L, true, "x", me));
        Admin op = admin(7, Admin.AdminRole.OPERATOR);
        when(admins.findById(7L)).thenReturn(Optional.of(op));
        assertThrows(IllegalArgumentException.class, () -> service.setBlocked(7L, true, " ", me));
        service.setBlocked(7L, true, "нарушение", me);
        assertFalse(op.getIsActive());
    }

    @Test
    void permissionsMatrix() {
        assertFalse(StaffAccess.permissions(admin(1, Admin.AdminRole.OPERATOR)).contains("finance"));
        assertFalse(StaffAccess.permissions(admin(1, Admin.AdminRole.SENIOR_OPERATOR)).contains("finance"));
        assertTrue(StaffAccess.permissions(admin(1, Admin.AdminRole.SENIOR_OPERATOR)).contains("audit.all"));
        assertTrue(StaffAccess.permissions(admin(1, Admin.AdminRole.ADMIN)).containsAll(List.of("finance", "staff.manage")));
    }

    @Test
    void diffShowsOnlyChangedFields() {
        assertEquals("Роль: OPERATOR → ADMIN", AuditService.diff(Map.of("Имя", "A", "Роль", "OPERATOR"), Map.of("Имя", "A", "Роль", "ADMIN")));
        assertNull(AuditService.diff(Map.of("Имя", "A"), Map.of("Имя", "A")));
    }
}
