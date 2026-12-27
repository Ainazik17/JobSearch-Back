package job.search.kg.service.admin;

import job.search.kg.dto.request.admin.CreateCategoryRequest;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.repo.*;
import job.search.kg.service.ProfessionResolver;
import job.search.kg.service.staff.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

/** Сферы, категории и профессии в админке */
class AdminCategoryServiceTest {

    private final SphereRepository spheres = mock(SphereRepository.class);
    private final CategoryRepository categories = mock(CategoryRepository.class);
    private final SubcategoryRepository subs = mock(SubcategoryRepository.class);
    private final VacancyRepository vacancies = mock(VacancyRepository.class);
    private final ResumeRepository resumes = mock(ResumeRepository.class);
    private final AdminCategoryService service = new AdminCategoryService(spheres, categories, subs, vacancies, resumes,
            new ProfessionResolver(subs), mock(AuditService.class));
    private final Admin admin = Admin.builder().id(1L).email("a@x.kg").role(Admin.AdminRole.ADMIN).isActive(true).build();
    private final Sphere sphere = new Sphere();
    private final Category category = new Category();

    @BeforeEach
    void setUp() {
        sphere.setId(3);
        sphere.setNameRu("Общепит");
        category.setId(5);
        category.setNameRu("Кухня");
        category.setNameKy("Ашкана");
        category.setSphere(sphere);
        when(spheres.findById(3)).thenReturn(Optional.of(sphere));
        when(categories.findById(5)).thenReturn(Optional.of(category));
        when(categories.findBySphereId(3)).thenReturn(List.of(category));
        when(categories.save(any())).thenAnswer(i -> {
            Category c = i.getArgument(0);
            if (c.getId() == null) c.setId(6);
            return c;
        });
    }

    private static CreateCategoryRequest req(Integer sphereId, String ru, String ky) {
        CreateCategoryRequest r = new CreateCategoryRequest();
        r.setSphereId(sphereId);
        r.setNameRu(ru);
        r.setNameKy(ky);
        return r;
    }

    @Test
    void newCategoryIsLinkedToSphereAndGetsOtherProfession() {
        Category c = service.createCategory(req(3, "Зал", ""), admin);
        assertSame(sphere, c.getSphere());
        assertEquals("Зал", c.getNameKy()); // перевода нет — русское название
        verify(subs).save(argThat(s -> s.getCategory() == c && "Другое".equals(s.getNameRu())));
    }

    @Test
    void categoryNeedsSphereAndUniqueName() {
        assertThrows(IllegalArgumentException.class, () -> service.createCategory(req(null, "Зал", null), admin));
        assertThrows(ConflictException.class, () -> service.createCategory(req(3, "кухня", null), admin));
    }

    @Test
    void kyrgyzNameIsSaved() {
        assertEquals("Ашканалар", service.updateCategory(5, req(null, null, "Ашканалар"), admin).getNameKy());
    }

    @Test
    void usedCategoryIsNotDeleted() {
        when(vacancies.countByCategoryId(5)).thenReturn(2L);
        ConflictException e = assertThrows(ConflictException.class, () -> service.deleteCategory(5, admin));
        assertTrue(e.getMessage().length() <= 100);
        verify(categories, never()).delete(any());
        when(vacancies.countByCategoryId(5)).thenReturn(0L);
        service.deleteCategory(5, admin);
        verify(categories).delete(category);
    }

    @Test
    void sphereWithCategoriesIsNotDeleted() {
        when(categories.countBySphereId(3)).thenReturn(1L);
        assertTrue(assertThrows(ConflictException.class, () -> service.deleteSphere(3, admin)).getMessage().length() <= 100);
    }
}
