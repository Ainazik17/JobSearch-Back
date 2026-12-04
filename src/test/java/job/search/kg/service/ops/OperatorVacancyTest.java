package job.search.kg.service.ops;

import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.repo.*;
import job.search.kg.service.staff.AuditService;
import job.search.kg.telegram.TelegramService;
import job.search.kg.telegram.notification.VacancyNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OperatorVacancyTest {

    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final VacancyResponseRepository responses = mock(VacancyResponseRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CityRepository cities = mock(CityRepository.class);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final SubcategoryRepository subcategories = mock(SubcategoryRepository.class);
    private final OperatorPeopleService people = mock(OperatorPeopleService.class);
    private final OperatorResumeService resumes = mock(OperatorResumeService.class);
    private final AuditService audit = mock(AuditService.class);
    private final OperatorVacancyService service = new OperatorVacancyService(vacancies, responses, companies, cities, categories,
            subcategories, mock(AdminAuditRepository.class), people, resumes, audit, mock(VacancyNotificationService.class),
            mock(TelegramService.class));

    private final Admin operator = Admin.builder().id(10L).email("op@x.kg").role(Admin.AdminRole.OPERATOR).isActive(true).build();
    private final Admin senior = Admin.builder().id(11L).email("s@x.kg").role(Admin.AdminRole.SENIOR_OPERATOR).isActive(true).build();
    private User owner;

    @BeforeEach
    void setUp() {
        owner = new User();
        owner.setId(5L);
        owner.setTelegramId(555L);
        owner.setPhone("+996700000001");
        Company c = new Company();
        c.setId(3L);
        c.setName("ОсОО Тест");
        c.setUser(owner);
        when(companies.findById(3L)).thenReturn(Optional.of(c));
        City city = new City();
        city.setId(1);
        when(cities.findById(1)).thenReturn(Optional.of(city));
        Category cat = new Category();
        cat.setId(2);
        when(categories.findById(2)).thenReturn(Optional.of(cat));
        Subcategory sub = new Subcategory();
        sub.setId(4);
        when(subcategories.findById(4)).thenReturn(Optional.of(sub));
        when(vacancies.save(any())).thenAnswer(i -> {
            Vacancy v = i.getArgument(0);
            if (v.getId() == null) v.setId(70L);
            return v;
        });
        when(responses.countByVacancyIds(any())).thenReturn(List.of());
    }

    private VacancyRequest req(String consent) {
        return new VacancyRequest(3L, null, null, "Грузчик", 1, "Свердловский", "ул. Ленина 1", 2, 4, 3, 30000, 40000,
                "5/2", "Без вредных привычек", 1, "Погрузка", null, "Обед за счёт компании", consent, consent != null);
    }

    @Test
    void createsDraftForCompanyWithComposedTextForApp() {
        var v = service.create(req("CALL"), operator);
        assertEquals(Vacancy.ModerationStatus.DRAFT, v.row().status());
        assertFalse(v.row().visible());
        assertEquals("ОсОО Тест", v.row().companyName());
        assertEquals("от 30 000 до 40 000 сом", v.row().salary());
        assertEquals("Свердловский, ул. Ленина 1", v.address());
        assertEquals("+996700000001", v.phone()); // телефон компании, если не указан
        verify(vacancies).save(argThat(x -> x.getDescription().contains("Обязанности:\nПогрузка")
                && x.getDescription().contains("Требования:\nБез вредных привычек") && x.getDescription().contains("Нужно сотрудников: 3")));
        verify(people).notifyCreated(eq(owner), contains("Грузчик"));
    }

    @Test
    void consentRequiredAndSalaryRangeChecked() {
        assertThrows(IllegalArgumentException.class, () -> service.create(req(null), operator));
        var bad = new VacancyRequest(3L, null, null, "Грузчик", 1, null, null, 2, 4, 1, 50000, 40000, null, null, null, null,
                null, null, "CALL", true);
        assertThrows(IllegalArgumentException.class, () -> service.create(bad, operator));
    }

    private Vacancy existing(Vacancy.ModerationStatus st, boolean active) {
        Vacancy v = new Vacancy();
        v.setId(70L);
        v.setTitle("Грузчик");
        v.setUser(owner);
        v.setModerationStatus(st);
        v.setIsActive(active);
        v.setCreatedByAdminId(10L);
        when(vacancies.findById(70L)).thenReturn(Optional.of(v));
        return v;
    }

    @Test
    void operatorPublishNeedsSeniorAndSetsThirtyDayTerm() {
        Vacancy v = existing(Vacancy.ModerationStatus.DRAFT, false);
        service.status(70L, new StatusAction("PUBLISH", null), operator);
        assertEquals(Vacancy.ModerationStatus.PENDING_REVIEW, v.getModerationStatus());
        assertThrows(AccessDeniedException.class, () -> service.status(70L, new StatusAction("APPROVE", null), operator));
        service.status(70L, new StatusAction("APPROVE", null), senior);
        assertTrue(v.getIsActive());
        assertNotNull(v.getPublishedAt());
        assertTrue(v.getExpiresAt().isAfter(LocalDateTime.now().plusDays(29)));
    }

    @Test
    void extendAddsDaysAndRepublishesExpired() {
        Vacancy v = existing(Vacancy.ModerationStatus.EXPIRED, false);
        v.setExpiresAt(LocalDateTime.now().minusDays(2));
        service.extend(70L, 14, operator);
        assertEquals(Vacancy.ModerationStatus.PUBLISHED, v.getModerationStatus());
        assertTrue(v.getIsActive());
        assertTrue(v.getExpiresAt().isAfter(LocalDateTime.now().plusDays(13)));

        LocalDateTime term = v.getExpiresAt();
        service.extend(70L, 30, operator);
        assertEquals(term.plusDays(30), v.getExpiresAt()); // от текущего срока, а не от сегодня

        Vacancy draft = existing(Vacancy.ModerationStatus.DRAFT, false);
        assertThrows(ConflictException.class, () -> service.extend(70L, 30, operator));
    }

    @Test
    void schedulerExpiresOverdue() {
        Vacancy v = existing(Vacancy.ModerationStatus.PUBLISHED, true);
        v.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(vacancies.findExpiredPublished(any())).thenReturn(List.of(v));
        service.expire();
        assertEquals(Vacancy.ModerationStatus.EXPIRED, v.getModerationStatus());
        assertFalse(v.getIsActive());
    }

    @Test
    void reflectsUserTogglesFromApp() {
        Vacancy v = existing(Vacancy.ModerationStatus.PUBLISHED, false);
        assertEquals(Vacancy.ModerationStatus.PAUSED, OperatorVacancyService.effective(v));
        v.setClosedAt(LocalDateTime.now());
        assertEquals(Vacancy.ModerationStatus.ARCHIVED, OperatorVacancyService.effective(v));
    }

    @Test
    void salaryText() {
        assertEquals("Договорная", OperatorVacancyService.salaryText(null, null));
        assertEquals("от 25 000 сом", OperatorVacancyService.salaryText(25000, null));
        assertEquals("до 1 000 сом", OperatorVacancyService.salaryText(null, 1000));
    }
}
