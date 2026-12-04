package job.search.kg.service.ops;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.MinioStorageService;
import job.search.kg.service.staff.AuditService;
import job.search.kg.service.staff.StaffAccess;
import job.search.kg.service.user.UserContactService;
import job.search.kg.telegram.notification.ResumeNotificationService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Анкеты соискателей в админке (ТЗ, п. 3): создание оператором (в т.ч. до регистрации человека), правка, черновик,
 * публикация, приостановка, архив, поиск, история изменений. Это те же резюме, что видны в приложении и боте.
 * Публикация оператором уходит на проверку старшему; старший и администратор публикуют сразу.
 */
@Service
@RequiredArgsConstructor
public class OperatorResumeService {

    static final Set<String> CONSENT = Set.of("CALL", "IN_PERSON", "MESSAGE");

    private final ResumeRepository resumeRepository;
    private final CityRepository cityRepository;
    private final CategoryRepository categoryRepository;
    private final SubcategoryRepository subcategoryRepository;
    private final AdminRepository adminRepository;
    private final AdminAuditRepository auditRepository;
    private final OperatorPeopleService people;
    private final AuditService audit;
    private final MinioStorageService storage;
    private final ResumeNotificationService resumeNotifications;

    @Transactional(readOnly = true)
    public Page<ResumeRow> list(String q, Resume.ModerationStatus status, Integer cityId, Integer categoryId, Boolean byOperators,
                                Pageable pageable) {
        Specification<Resume> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (status != null) p.add(cb.equal(root.get("moderationStatus"), status));
            if (cityId != null) p.add(cb.equal(root.get("city").get("id"), cityId));
            if (categoryId != null) p.add(cb.equal(root.get("category").get("id"), categoryId));
            if (Boolean.TRUE.equals(byOperators)) p.add(cb.isNotNull(root.get("createdByAdminId")));
            if (q != null && !q.isBlank()) {
                String s = q.trim().replaceFirst("^[#№@]", "");
                Join<Resume, User> u = root.join("user", JoinType.LEFT);
                List<Predicate> or = new ArrayList<>();
                String like = "%" + s.toLowerCase(Locale.ROOT) + "%";
                or.add(cb.like(cb.lower(cb.coalesce(root.get("name"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(u.get("username"), "")), like));
                String digits = s.replaceAll("\\D", "");
                if (!digits.isEmpty()) {
                    if (digits.length() >= 4) {
                        or.add(cb.like(cb.coalesce(root.get("phone"), ""), "%" + digits + "%"));
                        or.add(cb.like(cb.coalesce(u.get("phone"), ""), "%" + digits + "%"));
                    }
                    if (digits.length() <= 15) {
                        long n = Long.parseLong(digits);
                        or.add(cb.equal(root.get("id"), n));
                        or.add(cb.equal(u.get("telegramId"), n));
                    }
                }
                p.add(cb.or(or.toArray(new Predicate[0])));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        Map<Long, String> names = adminNames();
        return resumeRepository.findAll(spec, pageable).map(r -> row(r, names));
    }

    @Transactional(readOnly = true)
    public ResumeView get(Long id) {
        return view(resume(id));
    }

    @Transactional
    public ResumeView create(ResumeRequest req, Admin by) {
        requireConsent(req.consentMethod(), req.consentConfirmed());
        User owner = people.resolveOwner(req.owner(), by);
        Resume r = new Resume();
        r.setUser(owner);
        apply(r, req, owner);
        r.setCreatedByAdminId(by.getId());
        r.setConsentMethod(req.consentMethod());
        r.setConsentConfirmedAt(LocalDateTime.now());
        setStatus(r, Resume.ModerationStatus.DRAFT, null);
        r.setCreatedAt(LocalDateTime.now());
        resumeRepository.save(r);
        audit.log(by, "RESUME_CREATE", "RESUME", r.getId(),
                "«" + r.getName() + "» для " + (owner.isPlaceholder() ? "предварительной записи " : "пользователя ") + owner.getPhone()
                        + ", согласие: " + req.consentMethod());
        people.notifyCreated(owner, "анкету «" + r.getName() + "»");
        return view(r);
    }

    @Transactional
    public ResumeView update(Long id, ResumeRequest req, Admin by) {
        Resume r = resume(id);
        Map<String, Object> before = snapshot(r);
        apply(r, req, r.getUser());
        r.setUpdatedAt(LocalDateTime.now());
        resumeRepository.save(r);
        String changes = AuditService.diff(before, snapshot(r));
        if (changes != null) audit.log(by, "RESUME_UPDATE", "RESUME", r.getId(), "«" + r.getName() + "»", changes);
        return view(r);
    }

    /** Жизненный цикл: DRAFT → (SUBMIT) PENDING_REVIEW → (APPROVE) PUBLISHED; PAUSE / ARCHIVE / REJECT (на исправление) */
    @Transactional
    public ResumeView status(Long id, StatusAction a, Admin by) {
        Resume r = resume(id);
        Resume.ModerationStatus prev = r.getModerationStatus();
        if (prev == Resume.ModerationStatus.BLOCKED) {
            throw new ConflictException("Заблокировано модератором — снять блокировку можно в разделе «Модерация»");
        }
        String action = a == null || a.action() == null ? "" : a.action().toUpperCase(Locale.ROOT);
        String comment = a == null ? null : a.comment();
        Resume.ModerationStatus next = switch (action) {
            // оператор «публикует» — уходит на проверку старшему; старший и админ — сразу в приложение
            case "PUBLISH", "SUBMIT" -> StaffAccess.isSenior(by) ? Resume.ModerationStatus.PUBLISHED : Resume.ModerationStatus.PENDING_REVIEW;
            case "APPROVE" -> {
                StaffAccess.requireSenior(by);
                yield Resume.ModerationStatus.PUBLISHED;
            }
            case "REJECT" -> {
                StaffAccess.requireSenior(by);
                if (comment == null || comment.isBlank()) throw new IllegalArgumentException("Напишите, что исправить");
                yield Resume.ModerationStatus.REJECTED;
            }
            case "PAUSE" -> Resume.ModerationStatus.PAUSED;
            case "ARCHIVE" -> Resume.ModerationStatus.ARCHIVED;
            case "DRAFT" -> Resume.ModerationStatus.DRAFT;
            default -> throw new IllegalArgumentException("Неизвестное действие");
        };
        if (prev == next) return view(r);
        if (prev == Resume.ModerationStatus.ARCHIVED && !StaffAccess.isSenior(by)) {
            throw new AccessDeniedException("Вернуть из архива может старший оператор");
        }
        setStatus(r, next, comment);
        r.setUpdatedAt(LocalDateTime.now());
        resumeRepository.save(r);
        audit.log(by, "RESUME_STATUS", "RESUME", r.getId(), "«" + r.getName() + "»: " + prev + " → " + next
                + (comment != null && !comment.isBlank() ? " (" + comment + ")" : ""));
        if (next == Resume.ModerationStatus.PUBLISHED && prev != Resume.ModerationStatus.PAUSED) {
            Long rid = r.getId();
            AfterCommit.run(() -> resumeNotifications.notifyEmployersAboutNewResume(rid));
        }
        return view(r);
    }

    @Transactional
    public ResumeView photo(Long id, MultipartFile file, Admin by) throws Exception {
        Resume r = resume(id);
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Выберите фото");
        String type = file.getContentType() == null ? "" : file.getContentType();
        if (!type.startsWith("image/")) throw new IllegalArgumentException("Нужна фотография");
        if (file.getSize() > 10L * 1024 * 1024) throw new IllegalArgumentException("Фото до 10 МБ");
        r.setProfilePhotoUrl(storage.uploadResumeFile(file, r.getId()));
        r.setUpdatedAt(LocalDateTime.now());
        resumeRepository.save(r);
        audit.log(by, "RESUME_UPDATE", "RESUME", r.getId(), "«" + r.getName() + "»: новое фото");
        return view(r);
    }

    // ---------- helpers ----------

    private void apply(Resume r, ResumeRequest req, User owner) {
        if (req.name() == null || req.name().isBlank()) throw new IllegalArgumentException("Укажите ФИО");
        if (req.cityId() == null || req.categoryId() == null || req.subcategoryId() == null) {
            throw new IllegalArgumentException("Укажите город и профессию");
        }
        r.setName(req.name().trim());
        String phone = UserContactService.normalize(req.phone() != null ? req.phone() : owner.getPhone());
        if (phone == null) throw new IllegalArgumentException("Укажите номер телефона");
        r.setPhone(phone);
        r.setCity(cityRepository.findById(req.cityId()).orElseThrow(() -> new ResourceNotFoundException("Город не найден")));
        r.setCategory(categoryRepository.findById(req.categoryId()).orElseThrow(() -> new ResourceNotFoundException("Категория не найдена")));
        r.setSubcategory(subcategoryRepository.findById(req.subcategoryId()).orElseThrow(() -> new ResourceNotFoundException("Профессия не найдена")));
        r.setExperience(req.experience());
        r.setEducation(trim(req.education()));
        r.setAge(req.age());
        if (req.gender() != null) r.setGender(req.gender());
        r.setDesiredSalary(trim(req.desiredSalary()));
        r.setWorkSchedule(trim(req.workSchedule()));
        r.setDescription(trim(req.description()));
    }

    private static void setStatus(Resume r, Resume.ModerationStatus s, String comment) {
        r.setModerationStatus(s);
        r.setIsActive(s == Resume.ModerationStatus.PUBLISHED);
        r.setModerationComment(comment == null || comment.isBlank() ? null : comment.trim());
    }

    static void requireConsent(String method, Boolean confirmed) {
        if (!Boolean.TRUE.equals(confirmed) || method == null || !CONSENT.contains(method)) {
            throw new IllegalArgumentException("Отметьте, что человек согласен, и как получено согласие (звонок, лично, сообщение)");
        }
    }

    private Map<String, Object> snapshot(Resume r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ФИО", r.getName());
        m.put("Телефон", r.getPhone());
        m.put("Город", r.getCity() == null ? null : r.getCity().getNameRu());
        m.put("Профессия", r.getSubcategory() == null ? null : r.getSubcategory().getNameRu());
        m.put("Опыт, лет", r.getExperience());
        m.put("Образование", r.getEducation());
        m.put("Возраст", r.getAge());
        m.put("Зарплата", r.getDesiredSalary());
        m.put("График", r.getWorkSchedule());
        m.put("О себе", r.getDescription());
        return m;
    }

    private ResumeView view(Resume r) {
        List<HistoryItem> history = auditRepository.findAll(
                        (root, q, cb) -> cb.and(cb.equal(root.get("entityType"), "RESUME"), cb.equal(root.get("entityId"), r.getId())),
                        org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "createdAt"))
                .stream().map(a -> new HistoryItem(a.getCreatedAt(), a.getAdminEmail(), a.getAction(), a.getSummary(), a.getChanges()))
                .toList();
        String photo = null;
        try {
            photo = storage.resolveUrl(r.getProfilePhotoUrl());
        } catch (Exception ignored) {
        }
        return new ResumeView(row(r, adminNames()), r.getCity() == null ? null : r.getCity().getId(),
                r.getCategory() == null ? null : r.getCategory().getId(), r.getSubcategory() == null ? null : r.getSubcategory().getId(),
                r.getEducation(), r.getGender(), r.getDesiredSalary(), r.getWorkSchedule(), r.getDescription(), photo,
                r.getModerationComment(), r.getConsentMethod(), r.getConsentConfirmedAt(), history);
    }

    private ResumeRow row(Resume r, Map<Long, String> names) {
        return new ResumeRow(r.getId(), r.getName(), r.getPhone(), r.getCity() == null ? null : r.getCity().getNameRu(),
                r.getCategory() == null ? null : r.getCategory().getNameRu(), r.getSubcategory() == null ? null : r.getSubcategory().getNameRu(),
                r.getExperience(), r.getAge(), r.getModerationStatus(), Boolean.TRUE.equals(r.getIsActive()),
                OperatorPeopleService.person(r.getUser()), r.getCreatedByAdminId(),
                r.getCreatedByAdminId() == null ? null : names.get(r.getCreatedByAdminId()), r.getCreatedAt(), r.getUpdatedAt());
    }

    Map<Long, String> adminNames() {
        Map<Long, String> m = new HashMap<>();
        adminRepository.findAll().forEach(a -> m.put(a.getId(), a.getName()));
        return m;
    }

    private Resume resume(Long id) {
        return resumeRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Анкета не найдена"));
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @SuppressWarnings("unused")
    private static void conflict(String m) {
        throw new ConflictException(m);
    }
}
