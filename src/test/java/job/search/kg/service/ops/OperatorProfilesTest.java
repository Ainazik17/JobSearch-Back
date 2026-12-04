package job.search.kg.service.ops;

import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.*;
import job.search.kg.repo.*;
import job.search.kg.service.MinioStorageService;
import job.search.kg.service.staff.AuditService;
import job.search.kg.telegram.TelegramService;
import job.search.kg.telegram.notification.ResumeNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OperatorProfilesTest {

    private final UserRepository users = mock(UserRepository.class);
    private final ResumeRepository resumes = mock(ResumeRepository.class);
    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final GigRepository gigs = mock(GigRepository.class);
    private final WorkerOfferRepository offers = mock(WorkerOfferRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final TelegramService telegram = mock(TelegramService.class);
    private final OperatorPeopleService people = new OperatorPeopleService(users, resumes, vacancies, companies, gigs, offers, audit, telegram);
    private final CityRepository cities = mock(CityRepository.class);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final SubcategoryRepository subcategories = mock(SubcategoryRepository.class);
    private final OperatorResumeService resumeService = new OperatorResumeService(resumes, cities, categories, subcategories,
            mock(AdminRepository.class), mock(AdminAuditRepository.class), people, audit, mock(MinioStorageService.class),
            mock(ResumeNotificationService.class));

    private final Admin operator = Admin.builder().id(10L).email("op@x.kg").name("Оп").role(Admin.AdminRole.OPERATOR).isActive(true).build();
    private final Admin senior = Admin.builder().id(11L).email("s@x.kg").name("Ст").role(Admin.AdminRole.SENIOR_OPERATOR).isActive(true).build();

    @BeforeEach
    void setUp() {
        when(users.save(any())).thenAnswer(i -> {
            User u = i.getArgument(0);
            if (u.getId() == null) u.setId(500L);
            return u;
        });
        when(resumes.save(any())).thenAnswer(i -> {
            Resume r = i.getArgument(0);
            if (r.getId() == null) r.setId(900L);
            return r;
        });
        City c = new City();
        c.setId(1);
        when(cities.findById(1)).thenReturn(Optional.of(c));
        Category cat = new Category();
        cat.setId(2);
        when(categories.findById(2)).thenReturn(Optional.of(cat));
        Subcategory sub = new Subcategory();
        sub.setId(3);
        when(subcategories.findById(3)).thenReturn(Optional.of(sub));
    }

    private ResumeRequest req(Owner owner, String consent) {
        return new ResumeRequest(owner, "Асан Асанов", null, 1, 2, 3, 5, "Среднее", 30, null, "30 000 сом", "5/2", "Грузчик",
                consent, consent != null);
    }

    @Test
    void createsPlaceholderForUnregisteredPerson() {
        when(users.findByPhoneDigits("996700123456")).thenReturn(List.of());
        var v = resumeService.create(req(new Owner(null, "Асан Асанов", "0700 123 456"), "CALL"), operator);
        assertFalse(v.row().owner().registered());
        assertEquals(Resume.ModerationStatus.DRAFT, v.row().status());
        assertFalse(v.row().visible());
        verify(users).save(argThat(u -> u.isPlaceholder() && "+996700123456".equals(u.getPhone())));
        verify(audit).log(eq(operator), eq("RESUME_CREATE"), eq("RESUME"), eq(900L), contains("CALL"));
        verifyNoInteractions(telegram); // предварительному писать некуда
    }

    @Test
    void reusesExistingPersonByPhoneInsteadOfDuplicate() {
        User real = new User();
        real.setId(42L);
        real.setTelegramId(777L);
        real.setPhone("996700123456");
        when(users.findByPhoneDigits("996700123456")).thenReturn(List.of(real));
        var v = resumeService.create(req(new Owner(null, "Асан", "+996 700 123 456"), "IN_PERSON"), operator);
        assertTrue(v.row().owner().registered());
        assertEquals(42L, v.row().owner().userId());
        verify(users, never()).save(any());
    }

    @Test
    void consentIsRequired() {
        assertThrows(IllegalArgumentException.class,
                () -> resumeService.create(req(new Owner(null, "Асан", "0700123456"), null), operator));
    }

    @Test
    void operatorPublishGoesToReviewSeniorPublishes() {
        Resume r = new Resume();
        r.setId(900L);
        r.setName("Асан");
        r.setUser(new User());
        r.getUser().setTelegramId(777L);
        r.setModerationStatus(Resume.ModerationStatus.DRAFT);
        r.setIsActive(false);
        when(resumes.findById(900L)).thenReturn(Optional.of(r));

        resumeService.status(900L, new StatusAction("PUBLISH", null), operator);
        assertEquals(Resume.ModerationStatus.PENDING_REVIEW, r.getModerationStatus());
        assertFalse(r.getIsActive());

        assertThrows(AccessDeniedException.class, () -> resumeService.status(900L, new StatusAction("APPROVE", null), operator));
        resumeService.status(900L, new StatusAction("APPROVE", null), senior);
        assertEquals(Resume.ModerationStatus.PUBLISHED, r.getModerationStatus());
        assertTrue(r.getIsActive());
    }

    @Test
    void linksPlaceholderContentWhenPersonRegisters() {
        User placeholder = new User();
        placeholder.setId(500L);
        placeholder.setTelegramId(User.PLACEHOLDER_TELEGRAM_BASE - 1);
        placeholder.setPhone("+996700123456");
        Resume r = new Resume();
        r.setName("Асан");
        r.setUser(placeholder);
        User real = new User();
        real.setId(42L);
        real.setTelegramId(777L);
        real.setPhone("996700123456");
        when(users.findPlaceholdersByPhone("+996700123456")).thenReturn(List.of(placeholder));
        when(resumes.findByUser(placeholder)).thenReturn(List.of(r));
        when(companies.findByUser(any())).thenReturn(Optional.empty());
        when(offers.findByUser(any())).thenReturn(Optional.empty());

        people.linkPlaceholders(real);

        assertSame(real, r.getUser());
        assertEquals(42L, placeholder.getMergedIntoUserId());
        verify(audit).log(isNull(), eq("USER_LINK"), eq("USER"), eq(42L), contains("анкета «Асан»"));
    }

    @Test
    void telegramIsNeverCalledForPlaceholders() {
        assertTrue(User.isPlaceholderTelegramId(User.PLACEHOLDER_TELEGRAM_BASE - 123456789L));
        assertFalse(User.isPlaceholderTelegramId(-1001234567890L)); // настоящая группа
        assertFalse(User.isPlaceholderTelegramId(777L));
    }
}
