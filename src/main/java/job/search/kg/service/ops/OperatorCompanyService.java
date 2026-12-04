package job.search.kg.service.ops;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.AdminAuditRepository;
import job.search.kg.repo.CityRepository;
import job.search.kg.repo.CompanyRepository;
import job.search.kg.service.staff.AuditService;
import job.search.kg.service.staff.StaffAccess;
import job.search.kg.service.user.UserContactService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Работодатели в админке (ТЗ, п. 4): создание оператором, правка, проверка, блокировка, архивация, история.
 * Это те же компании, что видны в приложении. Созданную оператором проверяет старший (до проверки она скрыта).
 */
@Service
@RequiredArgsConstructor
public class OperatorCompanyService {

    private final CompanyRepository companyRepository;
    private final CityRepository cityRepository;
    private final AdminAuditRepository auditRepository;
    private final OperatorPeopleService people;
    private final OperatorResumeService resumes; // имена сотрудников
    private final AuditService audit;

    @Transactional(readOnly = true)
    public Page<CompanyRow> list(String q, Company.Status status, Boolean verified, Integer cityId, Pageable pageable) {
        Specification<Company> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (verified != null) p.add(cb.equal(root.get("verified"), verified));
            if (cityId != null) p.add(cb.equal(root.get("city").get("id"), cityId));
            if (q != null && !q.isBlank()) {
                String s = q.trim().replaceFirst("^[#№@]", "");
                Join<Company, User> u = root.join("user", JoinType.LEFT);
                String like = "%" + s.toLowerCase(Locale.ROOT) + "%";
                List<Predicate> or = new ArrayList<>();
                or.add(cb.like(cb.lower(cb.coalesce(root.get("name"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(root.get("contactName"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(u.get("username"), "")), like));
                String digits = s.replaceAll("\\D", "");
                if (digits.length() >= 4) {
                    or.add(cb.like(cb.coalesce(root.get("contactPhone"), ""), "%" + digits + "%"));
                    or.add(cb.like(cb.coalesce(u.get("phone"), ""), "%" + digits + "%"));
                }
                if (!digits.isEmpty() && digits.length() <= 15) or.add(cb.equal(root.get("id"), Long.parseLong(digits)));
                p.add(cb.or(or.toArray(new Predicate[0])));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        Map<Long, Long> vac = vacancies();
        Map<Long, String> names = resumes.adminNames();
        return companyRepository.findAll(spec, pageable).map(c -> row(c, vac, names));
    }

    @Transactional(readOnly = true)
    public CompanyView get(Long id) {
        return view(company(id));
    }

    @Transactional
    public CompanyView create(CompanyRequest req, Admin by) {
        OperatorResumeService.requireConsent(req.consentMethod(), req.consentConfirmed());
        User owner = people.resolveOwner(req.owner(), by);
        if (companyRepository.findByUser(owner).isPresent()) {
            throw new ConflictException("У этого человека уже есть компания — откройте её и отредактируйте");
        }
        Company c = new Company();
        c.setUser(owner);
        apply(c, req);
        c.setCreatedByAdminId(by.getId());
        c.setConsentMethod(req.consentMethod());
        c.setConsentConfirmedAt(LocalDateTime.now());
        // Старший / админ — сразу активна; оператор — на проверку старшему
        c.setStatus(StaffAccess.isSenior(by) ? Company.Status.ACTIVE : Company.Status.PENDING_REVIEW);
        c.setVerified(StaffAccess.isSenior(by));
        companyRepository.save(c);
        audit.log(by, "COMPANY_CREATE", "COMPANY", c.getId(), "«" + c.getName() + "», представитель " + c.getContactName()
                + ", " + c.getContactPhone() + ", согласие: " + req.consentMethod());
        people.notifyCreated(owner, "страницу компании «" + c.getName() + "»");
        return view(c);
    }

    @Transactional
    public CompanyView update(Long id, CompanyRequest req, Admin by) {
        Company c = company(id);
        Map<String, Object> before = snapshot(c);
        apply(c, req);
        companyRepository.save(c);
        String changes = AuditService.diff(before, snapshot(c));
        if (changes != null) audit.log(by, "COMPANY_UPDATE", "COMPANY", c.getId(), "«" + c.getName() + "»", changes);
        return view(c);
    }

    /** VERIFY / UNVERIFY / APPROVE / REJECT / BLOCK / UNBLOCK — старший и админ; ARCHIVE / RESTORE — старший и админ */
    @Transactional
    public CompanyView status(Long id, StatusAction a, Admin by) {
        StaffAccess.requireSenior(by);
        Company c = company(id);
        String action = a == null || a.action() == null ? "" : a.action().toUpperCase(Locale.ROOT);
        String comment = a == null || a.comment() == null ? null : a.comment().trim();
        Company.Status prev = c.getStatus();
        boolean prevVerified = Boolean.TRUE.equals(c.getVerified());
        switch (action) {
            case "VERIFY" -> c.setVerified(true);
            case "UNVERIFY" -> c.setVerified(false);
            case "APPROVE" -> {
                c.setStatus(Company.Status.ACTIVE);
                c.setVerified(true);
            }
            case "REJECT", "BLOCK" -> {
                if (comment == null || comment.isBlank()) throw new IllegalArgumentException("Укажите причину");
                c.setStatus(Company.Status.BLOCKED);
            }
            case "UNBLOCK", "RESTORE" -> c.setStatus(Company.Status.ACTIVE);
            case "ARCHIVE" -> c.setStatus(Company.Status.ARCHIVED);
            default -> throw new IllegalArgumentException("Неизвестное действие");
        }
        c.setStatusComment(comment == null || comment.isBlank() ? null : comment);
        companyRepository.save(c);
        audit.log(by, "COMPANY_STATUS", "COMPANY", c.getId(), "«" + c.getName() + "»: " + action
                        + (comment != null && !comment.isBlank() ? " (" + comment + ")" : ""),
                AuditService.diff(Map.of("Статус", prev, "Проверена", prevVerified),
                        Map.of("Статус", c.getStatus(), "Проверена", Boolean.TRUE.equals(c.getVerified()))));
        return view(c);
    }

    // ---------- helpers ----------

    private void apply(Company c, CompanyRequest req) {
        if (req.name() == null || req.name().isBlank()) throw new IllegalArgumentException("Укажите название компании");
        if (req.contactName() == null || req.contactName().isBlank()) throw new IllegalArgumentException("Укажите ФИО представителя");
        String phone = UserContactService.normalize(req.contactPhone());
        if (phone == null) throw new IllegalArgumentException("Укажите номер телефона представителя");
        c.setName(req.name().trim());
        c.setContactName(req.contactName().trim());
        c.setContactPhone(phone);
        c.setCity(req.cityId() == null ? null : cityRepository.findById(req.cityId())
                .orElseThrow(() -> new ResourceNotFoundException("Город не найден")));
        c.setAddress(trim(req.address()));
        c.setSphere(trim(req.sphere()));
        c.setAbout(trim(req.about()));
        if (req.type() != null) c.setType(trim(req.type()));
    }

    private Map<String, Object> snapshot(Company c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Название", c.getName());
        m.put("Представитель", c.getContactName());
        m.put("Телефон", c.getContactPhone());
        m.put("Город", c.getCity() == null ? null : c.getCity().getNameRu());
        m.put("Адрес", c.getAddress());
        m.put("Сфера", c.getSphere());
        m.put("Описание", c.getAbout());
        return m;
    }

    private CompanyView view(Company c) {
        List<HistoryItem> history = auditRepository.findAll(
                        (root, q, cb) -> cb.and(cb.equal(root.get("entityType"), "COMPANY"), cb.equal(root.get("entityId"), c.getId())),
                        Sort.by(Sort.Direction.DESC, "createdAt"))
                .stream().map(a -> new HistoryItem(a.getCreatedAt(), a.getAdminEmail(), a.getAction(), a.getSummary(), a.getChanges()))
                .toList();
        return new CompanyView(row(c, vacancies(), resumes.adminNames()), c.getCity() == null ? null : c.getCity().getId(),
                c.getAddress(), c.getAbout(), c.getType(), c.getStatusComment(), c.getConsentMethod(), c.getConsentConfirmedAt(), history);
    }

    private CompanyRow row(Company c, Map<Long, Long> vac, Map<Long, String> names) {
        return new CompanyRow(c.getId(), c.getName(), c.getContactName(), c.getContactPhone(),
                c.getCity() == null ? null : c.getCity().getNameRu(), c.getSphere(), c.getStatus(), Boolean.TRUE.equals(c.getVerified()),
                vac.getOrDefault(c.getUser().getId(), 0L), OperatorPeopleService.person(c.getUser()), c.getCreatedByAdminId(),
                c.getCreatedByAdminId() == null ? null : names.get(c.getCreatedByAdminId()), c.getCreatedAt());
    }

    private Map<Long, Long> vacancies() {
        Map<Long, Long> m = new HashMap<>();
        for (Object[] r : companyRepository.countActiveVacanciesByUser()) m.put((Long) r[0], (Long) r[1]);
        return m;
    }

    private Company company(Long id) {
        return companyRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Работодатель не найден"));
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
