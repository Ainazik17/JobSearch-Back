package job.search.kg.service.ops;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.staff.AuditService;
import job.search.kg.service.staff.StaffAccess;
import job.search.kg.service.user.UserContactService;
import job.search.kg.telegram.TelegramService;
import job.search.kg.telegram.notification.VacancyNotificationService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Вакансии от имени работодателя (ТЗ, п. 5): создание и правка, черновик, публикация (оператор — через проверку
 * старшего), приостановка, архив, продление публикации, поиск, отклики. Это те же вакансии, что в приложении и боте.
 * У вакансий, созданных операторами, срок публикации 30 дней; по истечении — статус «Срок истёк», можно продлить.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OperatorVacancyService {

    static final int DEFAULT_DAYS = 30;

    private final VacancyRepository vacancyRepository;
    private final VacancyResponseRepository responseRepository;
    private final CompanyRepository companyRepository;
    private final CityRepository cityRepository;
    private final CategoryRepository categoryRepository;
    private final SubcategoryRepository subcategoryRepository;
    private final AdminAuditRepository auditRepository;
    private final OperatorPeopleService people;
    private final OperatorResumeService resumes; // имена сотрудников
    private final AuditService audit;
    private final VacancyNotificationService notifications;
    private final TelegramService telegram;

    @Transactional(readOnly = true)
    public Page<VacancyRow> list(String q, Vacancy.ModerationStatus status, Integer cityId, Integer categoryId, Long companyId,
                                 Boolean byOperators, Pageable pageable) {
        Long companyOwner = companyId == null ? null : companyRepository.findById(companyId).map(c -> c.getUser().getId()).orElse(-1L);
        Specification<Vacancy> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (status != null) p.add(cb.equal(root.get("moderationStatus"), status));
            if (cityId != null) p.add(cb.equal(root.get("city").get("id"), cityId));
            if (categoryId != null) p.add(cb.equal(root.get("category").get("id"), categoryId));
            if (companyOwner != null) p.add(cb.equal(root.get("user").get("id"), companyOwner));
            if (Boolean.TRUE.equals(byOperators)) p.add(cb.isNotNull(root.get("createdByAdminId")));
            if (q != null && !q.isBlank()) {
                String s = q.trim().replaceFirst("^[#№@]", "");
                Join<Vacancy, User> u = root.join("user", JoinType.LEFT);
                String like = "%" + s.toLowerCase(Locale.ROOT) + "%";
                List<Predicate> or = new ArrayList<>();
                or.add(cb.like(cb.lower(cb.coalesce(root.get("title"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(root.get("companyName"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(u.get("username"), "")), like));
                String digits = s.replaceAll("\\D", "");
                if (digits.length() >= 4) or.add(cb.like(cb.coalesce(root.get("phone"), ""), "%" + digits + "%"));
                if (!digits.isEmpty() && digits.length() <= 15) or.add(cb.equal(root.get("id"), Long.parseLong(digits)));
                p.add(cb.or(or.toArray(new Predicate[0])));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        Page<Vacancy> page = vacancyRepository.findAll(spec, pageable);
        Map<Long, Long> counts = responses(page.getContent().stream().map(Vacancy::getId).toList());
        Map<Long, String> names = resumes.adminNames();
        Map<Long, Long> companies = companyIds(page.getContent());
        return page.map(v -> row(v, counts, names, companies));
    }

    @Transactional(readOnly = true)
    public VacancyView get(Long id) {
        return view(vacancy(id));
    }

    @Transactional
    public VacancyView create(VacancyRequest req, Admin by) {
        OperatorResumeService.requireConsent(req.consentMethod(), req.consentConfirmed());
        User owner;
        String companyName;
        if (req.companyId() != null) {
            Company c = companyRepository.findById(req.companyId()).orElseThrow(() -> new ResourceNotFoundException("Работодатель не найден"));
            if (c.getStatus() == Company.Status.BLOCKED || c.getStatus() == Company.Status.ARCHIVED) {
                throw new ConflictException("Работодатель заблокирован или в архиве");
            }
            owner = c.getUser();
            companyName = c.getName();
        } else {
            owner = people.resolveOwner(req.owner(), by);
            companyName = req.companyName();
        }
        Vacancy v = new Vacancy();
        v.setUser(owner);
        v.setCompanyName(companyName == null || companyName.isBlank() ? null : companyName.trim());
        apply(v, req, owner);
        v.setCreatedByAdminId(by.getId());
        v.setConsentMethod(req.consentMethod());
        v.setConsentConfirmedAt(LocalDateTime.now());
        setStatus(v, Vacancy.ModerationStatus.DRAFT, null);
        v.setCreatedAt(LocalDateTime.now());
        vacancyRepository.save(v);
        audit.log(by, "VACANCY_CREATE", "VACANCY", v.getId(), "«" + v.getTitle() + "»"
                + (v.getCompanyName() != null ? ", " + v.getCompanyName() : "") + ", согласие: " + req.consentMethod());
        people.notifyCreated(owner, "вакансию «" + v.getTitle() + "»");
        return view(v);
    }

    @Transactional
    public VacancyView update(Long id, VacancyRequest req, Admin by) {
        Vacancy v = vacancy(id);
        Map<String, Object> before = snapshot(v);
        if (req.companyName() != null && req.companyId() == null) v.setCompanyName(req.companyName().isBlank() ? null : req.companyName().trim());
        apply(v, req, v.getUser());
        v.setUpdatedAt(LocalDateTime.now());
        vacancyRepository.save(v);
        String changes = AuditService.diff(before, snapshot(v));
        if (changes != null) audit.log(by, "VACANCY_UPDATE", "VACANCY", v.getId(), "«" + v.getTitle() + "»", changes);
        return view(v);
    }

    @Transactional
    public VacancyView status(Long id, StatusAction a, Admin by) {
        Vacancy v = vacancy(id);
        Vacancy.ModerationStatus prev = effective(v);
        if (prev == Vacancy.ModerationStatus.BLOCKED) {
            throw new ConflictException("Заблокировано модератором — снять блокировку можно в разделе «Модерация»");
        }
        String action = a == null || a.action() == null ? "" : a.action().toUpperCase(Locale.ROOT);
        String comment = a == null ? null : a.comment();
        Vacancy.ModerationStatus next = switch (action) {
            case "PUBLISH", "SUBMIT" -> StaffAccess.isSenior(by) ? Vacancy.ModerationStatus.PUBLISHED : Vacancy.ModerationStatus.PENDING_REVIEW;
            case "APPROVE" -> {
                StaffAccess.requireSenior(by);
                yield Vacancy.ModerationStatus.PUBLISHED;
            }
            case "REJECT" -> {
                StaffAccess.requireSenior(by);
                if (comment == null || comment.isBlank()) throw new IllegalArgumentException("Напишите, что исправить");
                yield Vacancy.ModerationStatus.REJECTED;
            }
            case "PAUSE" -> Vacancy.ModerationStatus.PAUSED;
            case "ARCHIVE" -> Vacancy.ModerationStatus.ARCHIVED;
            case "DRAFT" -> Vacancy.ModerationStatus.DRAFT;
            default -> throw new IllegalArgumentException("Неизвестное действие");
        };
        if (prev == next) return view(v);
        if (prev == Vacancy.ModerationStatus.ARCHIVED && !StaffAccess.isSenior(by)) {
            throw new AccessDeniedException("Вернуть из архива может старший оператор");
        }
        boolean firstPublish = next == Vacancy.ModerationStatus.PUBLISHED && v.getPublishedAt() == null;
        setStatus(v, next, comment);
        if (next == Vacancy.ModerationStatus.PUBLISHED) {
            if (v.getPublishedAt() == null) v.setPublishedAt(LocalDateTime.now());
            // срок публикации — у вакансий, созданных операторами
            if (v.getCreatedByAdminId() != null && (v.getExpiresAt() == null || v.getExpiresAt().isBefore(LocalDateTime.now()))) {
                v.setExpiresAt(LocalDateTime.now().plusDays(defaultDays()));
            }
        }
        if (next == Vacancy.ModerationStatus.ARCHIVED) v.setClosedAt(LocalDateTime.now());
        v.setUpdatedAt(LocalDateTime.now());
        vacancyRepository.save(v);
        audit.log(by, "VACANCY_STATUS", "VACANCY", v.getId(), "«" + v.getTitle() + "»: " + prev + " → " + next
                + (comment != null && !comment.isBlank() ? " (" + comment + ")" : ""));
        if (firstPublish) {
            Long vid = v.getId();
            AfterCommit.run(() -> notifications.notifyUsersAboutNewVacancy(vid));
        }
        return view(v);
    }

    /** Продление публикации на N дней (от текущего срока или от сегодня, если срок прошёл) */
    @Transactional
    public VacancyView extend(Long id, Integer days, Admin by) {
        int d = days == null ? defaultDays() : days;
        if (d < 1 || d > 90) throw new IllegalArgumentException("Продлить можно на 1–90 дней");
        Vacancy v = vacancy(id);
        Vacancy.ModerationStatus st = effective(v);
        if (st != Vacancy.ModerationStatus.PUBLISHED && st != Vacancy.ModerationStatus.EXPIRED) {
            throw new ConflictException("Продлить можно опубликованную вакансию или с истёкшим сроком");
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime before = v.getExpiresAt();
        LocalDateTime base = before != null && before.isAfter(now) ? before : now;
        v.setExpiresAt(base.plusDays(d));
        setStatus(v, Vacancy.ModerationStatus.PUBLISHED, null);
        v.setUpdatedAt(now);
        vacancyRepository.save(v);
        audit.log(by, "VACANCY_EXTEND", "VACANCY", v.getId(), "«" + v.getTitle() + "» продлена на " + d + " дн.",
                AuditService.diff(mapOf("Опубликована до", before), mapOf("Опубликована до", v.getExpiresAt())));
        return view(v);
    }

    @Transactional(readOnly = true)
    public List<ResponseRow> responses(Long id) {
        vacancy(id);
        return responseRepository.findByVacancyIdOrderByCreatedAtDesc(id).stream().map(r -> {
            User a = r.getApplicant();
            String name = a == null ? null : (Objects.toString(a.getFirstName(), "") + " " + Objects.toString(a.getLastName(), "")).trim();
            return new ResponseRow(r.getId(), name, a == null ? null : a.getUsername(),
                    r.getResume() == null ? null : r.getResume().getName(),
                    r.getResume() != null && r.getResume().getPhone() != null ? r.getResume().getPhone() : a == null ? null : a.getPhone(),
                    r.getMessage(), r.getStatus() == null ? null : r.getStatus().name(), r.getCreatedAt());
        }).toList();
    }

    /** Каждый час: истёкшие вакансии операторов снимаются с публикации, владелец получает сообщение */
    @Scheduled(cron = "0 15 * * * ?")
    @Transactional
    public void expire() {
        for (Vacancy v : vacancyRepository.findExpiredPublished(LocalDateTime.now())) {
            setStatus(v, Vacancy.ModerationStatus.EXPIRED, "Срок публикации истёк");
            vacancyRepository.save(v);
            audit.log(null, "VACANCY_EXPIRED", "VACANCY", v.getId(), "«" + v.getTitle() + "»: срок публикации истёк");
            Long tg = v.getUser().getTelegramId();
            String title = v.getTitle();
            AfterCommit.run(() -> telegram.sendMessage(tg, "⏰ Срок публикации вакансии «" + title + "» истёк. " +
                    "Чтобы продлить, напишите в поддержку WORK KG."));
            log.info("Vacancy {} expired", v.getId());
        }
    }

    // ---------- helpers ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    /** Срок публикации вакансии оператора (раздел «Настройки») */
    private int defaultDays() {
        return appSettings == null ? DEFAULT_DAYS : appSettings.getInt("ops.vacancy-days");
    }

    private void apply(Vacancy v, VacancyRequest req, User owner) {
        if (req.title() == null || req.title().isBlank()) throw new IllegalArgumentException("Укажите название вакансии");
        if (req.cityId() == null || req.categoryId() == null || req.subcategoryId() == null) {
            throw new IllegalArgumentException("Укажите город и профессию");
        }
        if (req.salaryFrom() != null && req.salaryTo() != null && req.salaryFrom() > req.salaryTo()) {
            throw new IllegalArgumentException("Зарплата «от» больше, чем «до»");
        }
        if (req.headcount() != null && (req.headcount() < 1 || req.headcount() > 1000)) {
            throw new IllegalArgumentException("Количество сотрудников — от 1 до 1000");
        }
        String phone = UserContactService.normalize(req.phone() != null ? req.phone() : owner.getPhone());
        if (phone == null) throw new IllegalArgumentException("Укажите контактный номер");
        v.setTitle(req.title().trim());
        v.setCity(cityRepository.findById(req.cityId()).orElseThrow(() -> new ResourceNotFoundException("Город не найден")));
        v.setCategory(categoryRepository.findById(req.categoryId()).orElseThrow(() -> new ResourceNotFoundException("Категория не найдена")));
        v.setSubcategory(subcategoryRepository.findById(req.subcategoryId()).orElseThrow(() -> new ResourceNotFoundException("Профессия не найдена")));
        v.setDistrict(trim(req.district()));
        v.setAddress(composeAddress(req.district(), req.address()));
        v.setHeadcount(req.headcount());
        v.setSalaryFrom(req.salaryFrom());
        v.setSalaryTo(req.salaryTo());
        v.setSalary(salaryText(req.salaryFrom(), req.salaryTo()));
        v.setSchedule(trim(req.schedule()));
        v.setRequirements(trim(req.requirements()));
        v.setExperienceInYear(req.experience());
        v.setDuties(trim(req.duties()));
        v.setPhone(phone);
        v.setAdditionalInfo(trim(req.additionalInfo()));
        v.setDescription(composeDescription(req.additionalInfo(), req.duties(), req.requirements(), req.headcount()));
    }

    /** То, что видят приложение и бот: доп. информация + обязанности + требования */
    static String composeDescription(String info, String duties, String requirements, Integer headcount) {
        List<String> parts = new ArrayList<>();
        if (info != null && !info.isBlank()) parts.add(info.trim());
        if (headcount != null && headcount > 1) parts.add("Нужно сотрудников: " + headcount);
        if (duties != null && !duties.isBlank()) parts.add("Обязанности:\n" + duties.trim());
        if (requirements != null && !requirements.isBlank()) parts.add("Требования:\n" + requirements.trim());
        return parts.isEmpty() ? null : String.join("\n\n", parts);
    }

    static String salaryText(Integer from, Integer to) {
        if (from == null && to == null) return "Договорная";
        if (from != null && to != null) return from.equals(to) ? fmt(from) + " сом" : "от " + fmt(from) + " до " + fmt(to) + " сом";
        return from != null ? "от " + fmt(from) + " сом" : "до " + fmt(to) + " сом";
    }

    private static String fmt(int n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', ' ');
    }

    private static String composeAddress(String district, String address) {
        String d = trim(district), a = trim(address);
        if (d == null) return a;
        if (a == null) return d;
        return a.toLowerCase(Locale.ROOT).contains(d.toLowerCase(Locale.ROOT)) ? a : d + ", " + a;
    }

    private static void setStatus(Vacancy v, Vacancy.ModerationStatus s, String comment) {
        v.setModerationStatus(s);
        v.setIsActive(s == Vacancy.ModerationStatus.PUBLISHED);
        v.setModerationComment(comment == null || comment.isBlank() ? null : comment.trim());
    }

    /** Пользователь мог сам выключить / включить вакансию в приложении — показываем фактическое состояние */
    static Vacancy.ModerationStatus effective(Vacancy v) {
        Vacancy.ModerationStatus s = v.getModerationStatus();
        if (s == Vacancy.ModerationStatus.PUBLISHED && !Boolean.TRUE.equals(v.getIsActive())) {
            return v.getClosedAt() != null ? Vacancy.ModerationStatus.ARCHIVED : Vacancy.ModerationStatus.PAUSED;
        }
        if (s == Vacancy.ModerationStatus.PAUSED && Boolean.TRUE.equals(v.getIsActive())) return Vacancy.ModerationStatus.PUBLISHED;
        return s;
    }

    private Map<String, Object> snapshot(Vacancy v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Название", v.getTitle());
        m.put("Компания", v.getCompanyName());
        m.put("Город", v.getCity() == null ? null : v.getCity().getNameRu());
        m.put("Район", v.getDistrict());
        m.put("Адрес", v.getAddress());
        m.put("Профессия", v.getSubcategory() == null ? null : v.getSubcategory().getNameRu());
        m.put("Сотрудников", v.getHeadcount());
        m.put("Зарплата", v.getSalary());
        m.put("График", v.getSchedule());
        m.put("Требования", v.getRequirements());
        m.put("Опыт, лет", v.getExperienceInYear());
        m.put("Обязанности", v.getDuties());
        m.put("Телефон", v.getPhone());
        m.put("Доп. информация", v.getAdditionalInfo());
        return m;
    }

    private VacancyView view(Vacancy v) {
        List<HistoryItem> history = auditRepository.findAll(
                        (root, q, cb) -> cb.and(cb.equal(root.get("entityType"), "VACANCY"), cb.equal(root.get("entityId"), v.getId())),
                        Sort.by(Sort.Direction.DESC, "createdAt"))
                .stream().map(a -> new HistoryItem(a.getCreatedAt(), a.getAdminEmail(), a.getAction(), a.getSummary(), a.getChanges()))
                .toList();
        String info = v.getAdditionalInfo() != null || v.getCreatedByAdminId() != null ? v.getAdditionalInfo() : v.getDescription();
        return new VacancyView(row(v, responses(List.of(v.getId())), resumes.adminNames(), companyIds(List.of(v))),
                v.getCity() == null ? null : v.getCity().getId(), v.getDistrict(), v.getAddress(),
                v.getCategory() == null ? null : v.getCategory().getId(), v.getSubcategory() == null ? null : v.getSubcategory().getId(),
                v.getHeadcount(), v.getSalaryFrom(), v.getSalaryTo(), v.getSchedule(), v.getRequirements(), v.getExperienceInYear(),
                v.getDuties(), v.getPhone(), info, v.getModerationComment(), v.getConsentMethod(), v.getPublishedAt(), history);
    }

    private VacancyRow row(Vacancy v, Map<Long, Long> counts, Map<Long, String> names, Map<Long, Long> companies) {
        return new VacancyRow(v.getId(), v.getTitle(), v.getCompanyName(), companies.get(v.getUser().getId()),
                v.getCity() == null ? null : v.getCity().getNameRu(), v.getSubcategory() == null ? null : v.getSubcategory().getNameRu(),
                v.getSalary(), effective(v), Boolean.TRUE.equals(v.getIsActive()), counts.getOrDefault(v.getId(), 0L),
                OperatorPeopleService.person(v.getUser()), v.getCreatedByAdminId(),
                v.getCreatedByAdminId() == null ? null : names.get(v.getCreatedByAdminId()), v.getCreatedAt(), v.getExpiresAt());
    }

    private Map<Long, Long> responses(Collection<Long> ids) {
        Map<Long, Long> m = new HashMap<>();
        if (ids.isEmpty()) return m;
        for (Object[] r : responseRepository.countByVacancyIds(ids)) m.put((Long) r[0], (Long) r[1]);
        return m;
    }

    /** userId владельца → id его компании */
    private Map<Long, Long> companyIds(List<Vacancy> vacancies) {
        Map<Long, Long> m = new HashMap<>();
        for (Vacancy v : vacancies) {
            Long uid = v.getUser().getId();
            if (!m.containsKey(uid)) companyRepository.findByUserId(uid).ifPresent(c -> m.put(uid, c.getId()));
        }
        return m;
    }

    private Vacancy vacancy(Long id) {
        return vacancyRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Вакансия не найдена"));
    }

    private static Map<String, Object> mapOf(String k, Object v) {
        Map<String, Object> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
