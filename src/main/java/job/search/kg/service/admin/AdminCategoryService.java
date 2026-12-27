package job.search.kg.service.admin;

import job.search.kg.dto.request.admin.CreateCategoryRequest;
import job.search.kg.dto.request.admin.CreateSubcategoryRequest;
import job.search.kg.dto.response.SubcategoryResponse;
import job.search.kg.entity.Admin;
import job.search.kg.entity.Category;
import job.search.kg.entity.Sphere;
import job.search.kg.entity.Subcategory;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.ProfessionResolver;
import job.search.kg.service.staff.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Сферы → категории → профессии для вакансий и резюме.
 * Занятое (есть вакансии или резюме) не удаляем, а скрываем: объявления людей не должны потеряться.
 */
@Service
@RequiredArgsConstructor
public class AdminCategoryService {

    private static final Sort BY_ID = Sort.by("id");

    private final SphereRepository sphereRepository;
    private final CategoryRepository categoryRepository;
    private final SubcategoryRepository subcategoryRepository;
    private final VacancyRepository vacancyRepository;
    private final ResumeRepository resumeRepository;
    private final ProfessionResolver professions;
    private final AuditService audit;

    public record ProfessionNode(Integer id, String nameRu, String nameKy, String nameEn, boolean isActive, long used) {
    }

    public record CategoryNode(Integer id, Integer sphereId, String nameRu, String nameKy, String nameEn, boolean isActive,
                               long used, List<ProfessionNode> professions) {
    }

    /** id = null — категории, которые не привязаны ни к одной сфере (в приложении их не видно) */
    public record SphereNode(Integer id, String nameRu, String nameKy, String nameEn, boolean isActive, List<CategoryNode> categories) {
    }

    @Transactional(readOnly = true)
    public List<SphereNode> tree() {
        Map<Integer, Long> usedCategories = sum(vacancyRepository.countByCategories(), resumeRepository.countByCategories());
        Map<Integer, Long> usedProfessions = sum(vacancyRepository.countBySubcategories(), resumeRepository.countBySubcategories());
        Map<Integer, List<ProfessionNode>> byCategory = subcategoryRepository.findAll(BY_ID).stream()
                .collect(Collectors.groupingBy(s -> s.getCategory().getId(), Collectors.mapping(
                        s -> new ProfessionNode(s.getId(), s.getNameRu(), s.getNameKy(), s.getNameEn(),
                                Boolean.TRUE.equals(s.getIsActive()), usedProfessions.getOrDefault(s.getId(), 0L)),
                        Collectors.toList())));
        Map<Integer, List<CategoryNode>> bySphere = new HashMap<>();
        for (Category c : categoryRepository.findAll(BY_ID)) {
            Integer sphereId = c.getSphere() == null ? null : c.getSphere().getId();
            bySphere.computeIfAbsent(sphereId, k -> new ArrayList<>())
                    .add(new CategoryNode(c.getId(), sphereId, c.getNameRu(), c.getNameKy(), c.getNameEn(),
                            Boolean.TRUE.equals(c.getIsActive()), usedCategories.getOrDefault(c.getId(), 0L),
                            byCategory.getOrDefault(c.getId(), List.of())));
        }
        List<SphereNode> result = new ArrayList<>();
        for (Sphere s : sphereRepository.findAll(BY_ID)) {
            result.add(new SphereNode(s.getId(), s.getNameRu(), s.getNameKy(), s.getNameEn(),
                    Boolean.TRUE.equals(s.getIsActive()), bySphere.getOrDefault(s.getId(), List.of())));
        }
        if (bySphere.containsKey(null)) {
            result.add(new SphereNode(null, "Без сферы", null, null, false, bySphere.get(null)));
        }
        return result;
    }

    // ========== СФЕРЫ ==========

    @Transactional
    public void createSphere(CreateCategoryRequest req, Admin by) {
        String name = name(req.getNameRu());
        if (sphereRepository.findAll().stream().anyMatch(s -> s.getNameRu().equalsIgnoreCase(name))) throw duplicate();
        Sphere s = new Sphere();
        s.setNameRu(name);
        s.setNameKy(nameOr(req.getNameKy(), name));
        s.setNameEn(nameOr(req.getNameEn(), name));
        s.setIsActive(!Boolean.FALSE.equals(req.getIsActive()));
        sphereRepository.save(s);
        log(by, "CATEGORY_CREATE", "SPHERE", s.getId(), "Сфера «" + name + "» добавлена");
    }

    @Transactional
    public void updateSphere(Integer id, CreateCategoryRequest req, Admin by) {
        Sphere s = sphere(id);
        if (req.getNameRu() != null) {
            String name = name(req.getNameRu());
            if (sphereRepository.findAll().stream().anyMatch(x -> !x.getId().equals(id) && x.getNameRu().equalsIgnoreCase(name))) {
                throw duplicate();
            }
            s.setNameRu(name);
        }
        if (req.getNameKy() != null) s.setNameKy(nameOr(req.getNameKy(), s.getNameRu()));
        if (req.getNameEn() != null) s.setNameEn(nameOr(req.getNameEn(), s.getNameRu()));
        if (req.getIsActive() != null) s.setIsActive(req.getIsActive());
        sphereRepository.save(s);
        log(by, "CATEGORY_UPDATE", "SPHERE", id, "Сфера «" + s.getNameRu() + "» изменена" + hidden(s.getIsActive()));
    }

    @Transactional
    public void deleteSphere(Integer id, Admin by) {
        Sphere s = sphere(id);
        if (categoryRepository.countBySphereId(id) > 0) {
            throw new ConflictException("В сфере есть категории. Сначала удалите или перенесите их, либо скройте сферу");
        }
        sphereRepository.delete(s);
        log(by, "CATEGORY_DELETE", "SPHERE", id, "Сфера «" + s.getNameRu() + "» удалена");
    }

    // ========== КАТЕГОРИИ ==========

    @Transactional(readOnly = true)
    public List<Category> getAllCategories() {
        return categoryRepository.findAll(BY_ID);
    }

    @Transactional(readOnly = true)
    public Category getCategoryById(Integer id) {
        return categoryRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Категория не найдена"));
    }

    @Transactional
    public Category createCategory(CreateCategoryRequest req, Admin by) {
        // без сферы категория не видна в приложении
        if (req.getSphereId() == null) throw new IllegalArgumentException("Выберите сферу");
        String name = name(req.getNameRu());
        Sphere sphere = sphere(req.getSphereId());
        requireUniqueCategory(sphere.getId(), name, null);
        Category c = new Category();
        c.setSphere(sphere);
        c.setNameRu(name);
        c.setNameKy(nameOr(req.getNameKy(), name));
        c.setNameEn(nameOr(req.getNameEn(), name));
        c.setIsActive(!Boolean.FALSE.equals(req.getIsActive()));
        c = categoryRepository.save(c);
        professions.other(c); // чтобы в новой категории сразу можно было публиковаться
        log(by, "CATEGORY_CREATE", "CATEGORY", c.getId(), "Категория «" + name + "» добавлена в сферу «" + sphere.getNameRu() + "»");
        return c;
    }

    @Transactional
    public Category updateCategory(Integer id, CreateCategoryRequest req, Admin by) {
        Category c = getCategoryById(id);
        if (req.getSphereId() != null) c.setSphere(sphere(req.getSphereId()));
        if (req.getNameRu() != null) c.setNameRu(name(req.getNameRu()));
        if (c.getSphere() != null && (req.getNameRu() != null || req.getSphereId() != null)) {
            requireUniqueCategory(c.getSphere().getId(), c.getNameRu(), id);
        }
        if (req.getNameKy() != null) c.setNameKy(nameOr(req.getNameKy(), c.getNameRu()));
        if (req.getNameEn() != null) c.setNameEn(nameOr(req.getNameEn(), c.getNameRu()));
        if (req.getIsActive() != null) c.setIsActive(req.getIsActive());
        c = categoryRepository.save(c);
        log(by, "CATEGORY_UPDATE", "CATEGORY", id, "Категория «" + c.getNameRu() + "» изменена" + hidden(c.getIsActive()));
        return c;
    }

    @Transactional
    public void deleteCategory(Integer id, Admin by) {
        Category c = getCategoryById(id);
        requireUnused(vacancyRepository.countByCategoryId(id), resumeRepository.countByCategoryId(id));
        List<Subcategory> subs = subcategoryRepository.findByCategoryId(id);
        for (Subcategory s : subs) {
            requireUnused(vacancyRepository.countBySubcategoryId(s.getId()), resumeRepository.countBySubcategoryId(s.getId()));
        }
        subcategoryRepository.deleteAll(subs);
        categoryRepository.delete(c);
        log(by, "CATEGORY_DELETE", "CATEGORY", id, "Категория «" + c.getNameRu() + "» удалена, профессий внутри: " + subs.size());
    }

    // ========== ПРОФЕССИИ (подкатегории) ==========

    @Transactional(readOnly = true)
    public List<SubcategoryResponse> getSubcategoriesByCategory(Integer categoryId) {
        return subcategoryRepository.findByCategoryIdAndIsActive(categoryId, true).stream()
                .map(SubcategoryResponse::new)
                .toList();
    }

    @Transactional
    public SubcategoryResponse createSubcategory(CreateSubcategoryRequest req, Admin by) {
        Category category = getCategoryById(req.getCategoryId());
        String name = name(req.getNameRu());
        requireUniqueProfession(category.getId(), name, null);
        Subcategory s = new Subcategory();
        s.setCategory(category);
        s.setNameRu(name);
        s.setNameKy(nameOr(req.getNameKy(), name));
        s.setNameEn(nameOr(req.getNameEn(), name));
        s.setIsActive(!Boolean.FALSE.equals(req.getIsActive()));
        s = subcategoryRepository.save(s);
        log(by, "CATEGORY_CREATE", "PROFESSION", s.getId(), "Профессия «" + name + "» добавлена в «" + category.getNameRu() + "»");
        return new SubcategoryResponse(s);
    }

    @Transactional
    public SubcategoryResponse updateSubcategory(Integer id, CreateSubcategoryRequest req, Admin by) {
        Subcategory s = profession(id);
        if (req.getNameRu() != null) {
            String name = name(req.getNameRu());
            requireUniqueProfession(s.getCategory().getId(), name, id);
            s.setNameRu(name);
        }
        if (req.getNameKy() != null) s.setNameKy(nameOr(req.getNameKy(), s.getNameRu()));
        if (req.getNameEn() != null) s.setNameEn(nameOr(req.getNameEn(), s.getNameRu()));
        if (req.getIsActive() != null) s.setIsActive(req.getIsActive());
        s = subcategoryRepository.save(s);
        log(by, "CATEGORY_UPDATE", "PROFESSION", id, "Профессия «" + s.getNameRu() + "» изменена" + hidden(s.getIsActive()));
        return new SubcategoryResponse(s);
    }

    @Transactional
    public void deleteSubcategory(Integer id, Admin by) {
        Subcategory s = profession(id);
        requireUnused(vacancyRepository.countBySubcategoryId(id), resumeRepository.countBySubcategoryId(id));
        subcategoryRepository.delete(s);
        log(by, "CATEGORY_DELETE", "PROFESSION", id, "Профессия «" + s.getNameRu() + "» удалена");
    }

    // ---------- helpers ----------

    private Sphere sphere(Integer id) {
        return sphereRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Сфера не найдена"));
    }

    private Subcategory profession(Integer id) {
        return subcategoryRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Профессия не найдена"));
    }

    private void requireUniqueCategory(Integer sphereId, String name, Integer selfId) {
        if (categoryRepository.findBySphereId(sphereId).stream()
                .anyMatch(x -> !x.getId().equals(selfId) && x.getNameRu().equalsIgnoreCase(name))) throw duplicate();
    }

    private void requireUniqueProfession(Integer categoryId, String name, Integer selfId) {
        if (subcategoryRepository.findByCategoryId(categoryId).stream()
                .anyMatch(x -> !x.getId().equals(selfId) && x.getNameRu().equalsIgnoreCase(name))) throw duplicate();
    }

    private static ConflictException duplicate() {
        return new ConflictException("Такое название здесь уже есть");
    }

    private static void requireUnused(long vacancies, long resumes) {
        if (vacancies + resumes > 0) {
            throw new ConflictException("Удалить нельзя: вакансий — " + vacancies + ", резюме — " + resumes + ". Можно скрыть");
        }
    }

    private static String name(String s) {
        String t = s == null ? "" : s.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("Напишите название на русском");
        if (t.length() > 100) throw new IllegalArgumentException("Название — не длиннее 100 символов");
        return t;
    }

    /** Перевод не заполнен — показываем русское название, а не пустую строку */
    private static String nameOr(String s, String ru) {
        return s == null || s.isBlank() ? ru : name(s);
    }

    private static String hidden(Boolean active) {
        return Boolean.TRUE.equals(active) ? "" : " (скрыта)";
    }

    private void log(Admin by, String action, String type, Integer id, String summary) {
        audit.log(by, action, type, id.longValue(), summary);
    }

    private static Map<Integer, Long> sum(List<Object[]> a, List<Object[]> b) {
        Map<Integer, Long> m = new HashMap<>();
        for (List<Object[]> rows : List.of(a, b)) {
            for (Object[] r : rows) m.merge((Integer) r[0], ((Number) r[1]).longValue(), Long::sum);
        }
        return m;
    }
}
