package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.Company;
import job.search.kg.entity.Resume;
import job.search.kg.service.ops.OperatorCompanyService;
import job.search.kg.service.ops.OperatorPeopleService;
import job.search.kg.service.ops.OperatorResumeService;
import job.search.kg.service.staff.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** Соискатели и работодатели (ТЗ, п. 3–4). Доступно оператору, старшему, администратору; проверки — по матрице прав. */
@RestController
@RequestMapping("/api/admin/ops")
@RequiredArgsConstructor
@Tag(name = "Admin Ops: соискатели и работодатели")
public class AdminOpsProfilesController {

    private final StaffAccess access;
    private final OperatorPeopleService people;
    private final OperatorResumeService resumes;
    private final OperatorCompanyService companies;
    private final job.search.kg.service.ops.OperatorVacancyService vacancies;
    private final job.search.kg.repo.CityRepository cityRepository;
    private final job.search.kg.repo.CategoryRepository categoryRepository;
    private final job.search.kg.repo.SubcategoryRepository subcategoryRepository;

    public record Ref(Integer id, String name, Integer parentId) {
    }

    public record Dictionary(List<Ref> cities, List<Ref> categories, List<Ref> subcategories) {
    }

    @GetMapping("/dictionary")
    @Operation(summary = "Города, категории и профессии для форм")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Dictionary dictionary(Authentication auth) {
        access.current(auth);
        return new Dictionary(
                cityRepository.findAll().stream().map(c -> new Ref(c.getId(), c.getNameRu(), null)).toList(),
                categoryRepository.findAll().stream().map(c -> new Ref(c.getId(), label(c.getNameRu(), c.getIsActive()), null)).toList(),
                subcategoryRepository.findAll().stream()
                        .map(c -> new Ref(c.getId(), label(c.getNameRu(), c.getIsActive()), c.getCategory() == null ? null : c.getCategory().getId())).toList());
    }

    private static String label(String name, Boolean active) {
        return Boolean.FALSE.equals(active) ? name + " (скрыта)" : name;
    }

    @GetMapping("/people")
    @Operation(summary = "Поиск человека: имя, @ник, телефон, Telegram ID")
    public List<Person> people(@RequestParam String q, Authentication auth) {
        access.current(auth);
        return people.search(q);
    }

    // ---------- Соискатели ----------

    @GetMapping("/resumes")
    public Page<ResumeRow> resumes(@RequestParam(required = false) String q,
                                   @RequestParam(required = false) Resume.ModerationStatus status,
                                   @RequestParam(required = false) Integer cityId,
                                   @RequestParam(required = false) Integer categoryId,
                                   @RequestParam(required = false) Boolean byOperators,
                                   @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
                                   Authentication auth) {
        access.current(auth);
        return resumes.list(q, status, cityId, categoryId, byOperators, pageable);
    }

    @GetMapping("/resumes/{id}")
    public ResumeView resume(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return resumes.get(id);
    }

    @PostMapping("/resumes")
    @Operation(summary = "Создать анкету (черновик) от имени человека — с его согласия")
    public ResumeView createResume(@RequestBody ResumeRequest req, Authentication auth) {
        return resumes.create(req, access.current(auth));
    }

    @PutMapping("/resumes/{id}")
    public ResumeView updateResume(@PathVariable Long id, @RequestBody ResumeRequest req, Authentication auth) {
        return resumes.update(id, req, access.current(auth));
    }

    @PostMapping("/resumes/{id}/status")
    @Operation(summary = "PUBLISH / APPROVE / REJECT / PAUSE / ARCHIVE / DRAFT")
    public ResumeView resumeStatus(@PathVariable Long id, @RequestBody StatusAction action, Authentication auth) {
        return resumes.status(id, action, access.current(auth));
    }

    @PostMapping(value = "/resumes/{id}/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResumeView resumePhoto(@PathVariable Long id, @RequestParam("file") MultipartFile file, Authentication auth) throws Exception {
        return resumes.photo(id, file, access.current(auth));
    }

    // ---------- Работодатели ----------

    @GetMapping("/companies")
    public Page<CompanyRow> companies(@RequestParam(required = false) String q,
                                      @RequestParam(required = false) Company.Status status,
                                      @RequestParam(required = false) Boolean verified,
                                      @RequestParam(required = false) Integer cityId,
                                      @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
                                      Authentication auth) {
        access.current(auth);
        return companies.list(q, status, verified, cityId, pageable);
    }

    @GetMapping("/companies/{id}")
    public CompanyView company(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return companies.get(id);
    }

    @PostMapping("/companies")
    public CompanyView createCompany(@RequestBody CompanyRequest req, Authentication auth) {
        return companies.create(req, access.current(auth));
    }

    @PutMapping("/companies/{id}")
    public CompanyView updateCompany(@PathVariable Long id, @RequestBody CompanyRequest req, Authentication auth) {
        return companies.update(id, req, access.current(auth));
    }

    @PostMapping("/companies/{id}/status")
    @Operation(summary = "VERIFY / UNVERIFY / APPROVE / REJECT / BLOCK / UNBLOCK / ARCHIVE / RESTORE (старший и админ)")
    public CompanyView companyStatus(@PathVariable Long id, @RequestBody StatusAction action, Authentication auth) {
        return companies.status(id, action, access.current(auth));
    }

    // ---------- Вакансии (п. 5) ----------

    @GetMapping("/vacancies")
    public Page<VacancyRow> vacancies(@RequestParam(required = false) String q,
                                      @RequestParam(required = false) job.search.kg.entity.Vacancy.ModerationStatus status,
                                      @RequestParam(required = false) Integer cityId,
                                      @RequestParam(required = false) Integer categoryId,
                                      @RequestParam(required = false) Long companyId,
                                      @RequestParam(required = false) Boolean byOperators,
                                      @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
                                      Authentication auth) {
        access.current(auth);
        return vacancies.list(q, status, cityId, categoryId, companyId, byOperators, pageable);
    }

    @GetMapping("/vacancies/{id}")
    public VacancyView vacancy(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return vacancies.get(id);
    }

    @PostMapping("/vacancies")
    @Operation(summary = "Создать вакансию (черновик) от имени работодателя — с его согласия")
    public VacancyView createVacancy(@RequestBody VacancyRequest req, Authentication auth) {
        return vacancies.create(req, access.current(auth));
    }

    @PutMapping("/vacancies/{id}")
    public VacancyView updateVacancy(@PathVariable Long id, @RequestBody VacancyRequest req, Authentication auth) {
        return vacancies.update(id, req, access.current(auth));
    }

    @PostMapping("/vacancies/{id}/status")
    @Operation(summary = "PUBLISH / APPROVE / REJECT / PAUSE / ARCHIVE / DRAFT")
    public VacancyView vacancyStatus(@PathVariable Long id, @RequestBody StatusAction action, Authentication auth) {
        return vacancies.status(id, action, access.current(auth));
    }

    @PostMapping("/vacancies/{id}/extend")
    @Operation(summary = "Продлить публикацию на N дней (по умолчанию 30)")
    public VacancyView extendVacancy(@PathVariable Long id, @RequestBody(required = false) ExtendRequest req, Authentication auth) {
        return vacancies.extend(id, req == null ? null : req.days(), access.current(auth));
    }

    @GetMapping("/vacancies/{id}/responses")
    public List<ResponseRow> vacancyResponses(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return vacancies.responses(id);
    }
}
