package job.search.kg.service.ops;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.listing.ListingCategories;
import job.search.kg.service.listing.ListingMediaService;
import job.search.kg.service.staff.AuditService;
import job.search.kg.service.staff.StaffAccess;
import job.search.kg.service.user.UserContactService;
import job.search.kg.telegram.notification.GigNotificationService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Разовые задания от имени заказчиков (ТЗ, п. 6). Это те же задания, что в ленте «Подработка» приложения и бота:
 * в ленте видны статусы «Активное» и «Есть отклики». Оператор публикует через проверку старшего.
 */
@Service
@RequiredArgsConstructor
public class OperatorGigService {

    static final ZoneId BISHKEK = ZoneId.of("Asia/Bishkek");
    private static final ListingPhoto.Kind KIND = ListingPhoto.Kind.GIG;

    private final GigRepository gigRepository;
    private final CityRepository cityRepository;
    private final AdminAuditRepository auditRepository;
    private final OperatorPeopleService people;
    private final OperatorResumeService resumes; // имена сотрудников
    private final ListingMediaService media;
    private final AuditService audit;
    private final GigNotificationService notifications;
    private final ListingCategories categories;

    @Transactional(readOnly = true)
    public Page<GigRow> list(String q, Gig.Status status, String category, Integer cityId, Boolean byOperators, Pageable pageable) {
        Specification<Gig> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (category != null && !category.isBlank()) p.add(cb.equal(root.get("category"), category));
            if (cityId != null) p.add(cb.equal(root.get("city").get("id"), cityId));
            if (Boolean.TRUE.equals(byOperators)) p.add(cb.isNotNull(root.get("createdByAdminId")));
            if (q != null && !q.isBlank()) {
                String s = q.trim().replaceFirst("^[#№@]", "");
                Join<Gig, User> u = root.join("user", JoinType.LEFT);
                String like = "%" + s.toLowerCase(Locale.ROOT) + "%";
                List<Predicate> or = new ArrayList<>();
                or.add(cb.like(cb.lower(root.get("title")), like));
                or.add(cb.like(cb.lower(cb.coalesce(root.get("address"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(u.get("firstName"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(u.get("username"), "")), like));
                String digits = s.replaceAll("\\D", "");
                if (digits.length() >= 4) or.add(cb.like(cb.coalesce(root.get("phone"), ""), "%" + digits + "%"));
                if (!digits.isEmpty() && digits.length() <= 15) or.add(cb.equal(root.get("id"), Long.parseLong(digits)));
                p.add(cb.or(or.toArray(new Predicate[0])));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        Page<Gig> page = gigRepository.findAll(spec, pageable);
        Map<Long, Long> counts = media.contactCounts(KIND, page.getContent().stream().map(Gig::getId).toList());
        Map<Long, String> names = resumes.adminNames();
        return page.map(g -> row(g, counts, names));
    }

    @Transactional(readOnly = true)
    public GigView get(Long id) {
        return view(gig(id));
    }

    @Transactional
    public GigView create(GigRequest req, Admin by) {
        OperatorResumeService.requireConsent(req.consentMethod(), req.consentConfirmed());
        User owner = people.ownerOf(req.companyId(), req.owner(), by);
        Gig g = new Gig();
        g.setUser(owner);
        apply(g, req, owner, true);
        g.setCreatedByAdminId(by.getId());
        g.setConsentMethod(req.consentMethod());
        g.setConsentConfirmedAt(LocalDateTime.now());
        setStatus(g, Gig.Status.NEW, null);
        gigRepository.save(g);
        audit.log(by, "GIG_CREATE", "GIG", g.getId(), "«" + g.getTitle() + "», " + g.getWorkDate() + ", согласие: " + req.consentMethod());
        people.notifyCreated(owner, "разовое задание «" + g.getTitle() + "»");
        return view(g);
    }

    @Transactional
    public GigView update(Long id, GigRequest req, Admin by) {
        Gig g = gig(id);
        Map<String, Object> before = snapshot(g);
        apply(g, req, g.getUser(), !Objects.equals(req.workDate(), g.getWorkDate()));
        gigRepository.save(g);
        String changes = AuditService.diff(before, snapshot(g));
        if (changes != null) audit.log(by, "GIG_UPDATE", "GIG", g.getId(), "«" + g.getTitle() + "»", changes);
        return view(g);
    }

    @Transactional
    public GigView status(Long id, StatusAction a, Admin by) {
        Gig g = gig(id);
        Gig.Status prev = g.getStatus();
        String action = a == null || a.action() == null ? "" : a.action().toUpperCase(Locale.ROOT);
        String comment = a == null ? null : a.comment();
        if (prev == Gig.Status.BLOCKED && !action.equals("UNBLOCK")) {
            throw new ConflictException("Задание заблокировано — сначала разблокируйте");
        }
        Gig.Status next = switch (action) {
            case "PUBLISH", "SUBMIT" -> StaffAccess.isSenior(by) ? Gig.Status.ACTIVE : Gig.Status.PENDING_REVIEW;
            case "APPROVE" -> {
                StaffAccess.requireSenior(by);
                yield Gig.Status.ACTIVE;
            }
            case "REJECT" -> {
                StaffAccess.requireSenior(by);
                requireComment(comment, "Напишите, что исправить");
                yield Gig.Status.REJECTED;
            }
            case "BLOCK" -> {
                StaffAccess.requireSenior(by);
                requireComment(comment, "Укажите причину блокировки");
                yield Gig.Status.BLOCKED;
            }
            case "UNBLOCK" -> {
                StaffAccess.requireSenior(by);
                if (prev != Gig.Status.BLOCKED) throw new ConflictException("Задание не заблокировано");
                yield Gig.Status.NEW;
            }
            case "EXECUTOR_CHOSEN" -> Gig.Status.EXECUTOR_CHOSEN;
            case "IN_PROGRESS" -> Gig.Status.IN_PROGRESS;
            case "DONE" -> Gig.Status.DONE;
            case "CANCEL" -> Gig.Status.CANCELLED;
            case "ARCHIVE" -> Gig.Status.ARCHIVED;
            case "DRAFT" -> Gig.Status.NEW;
            default -> throw new IllegalArgumentException("Неизвестное действие");
        };
        if (next == Gig.Status.ACTIVE) {
            if (g.getWorkDate() != null && g.getWorkDate().isBefore(LocalDate.now(BISHKEK))) {
                throw new ConflictException("Дата задания прошла — измените дату и опубликуйте снова");
            }
            // уже откликались — сразу «Есть отклики»
            if (!media.contactCounts(KIND, List.of(g.getId())).isEmpty()) next = Gig.Status.HAS_RESPONSES;
        }
        if (prev == next) return view(g);
        boolean announce = next.visible() && !prev.visible() && g.getCreatedByAdminId() != null
                && (prev == Gig.Status.NEW || prev == Gig.Status.PENDING_REVIEW || prev == Gig.Status.REJECTED);
        setStatus(g, next, comment);
        gigRepository.save(g);
        audit.log(by, "GIG_STATUS", "GIG", g.getId(), "«" + g.getTitle() + "»: " + prev + " → " + next
                + (comment != null && !comment.isBlank() ? " (" + comment + ")" : ""));
        if (announce) {
            Long gid = g.getId();
            AfterCommit.run(() -> notifications.notifyWorkersAboutNewGig(gid));
        }
        return view(g);
    }

    /** Удалить навсегда вместе с фото и откликами. Обычно достаточно архива — поэтому только старший */
    @Transactional
    public void delete(Long id, Admin by) {
        StaffAccess.requireSenior(by);
        Gig g = gig(id);
        media.purge(KIND, id);
        gigRepository.delete(g);
        audit.log(by, "GIG_DELETE", "GIG", id, "«" + g.getTitle() + "» удалено навсегда");
    }

    @Transactional
    public GigView addPhoto(Long id, MultipartFile file, Admin by) throws Exception {
        Gig g = gig(id);
        media.addPhoto(KIND, id, file);
        audit.log(by, "GIG_PHOTO", "GIG", id, "«" + g.getTitle() + "»: добавлено фото");
        return view(g);
    }

    @Transactional
    public GigView removePhoto(Long id, Long photoId, Admin by) {
        Gig g = gig(id);
        media.removePhoto(KIND, id, photoId);
        audit.log(by, "GIG_PHOTO", "GIG", id, "«" + g.getTitle() + "»: удалено фото");
        return view(g);
    }

    @Transactional(readOnly = true)
    public List<ListingMediaService.Contact> responses(Long id) {
        gig(id);
        return media.contacts(KIND, id);
    }

    // ---------- helpers ----------

    private void apply(Gig g, GigRequest req, User owner, boolean checkDate) {
        if (req.title() == null || req.title().isBlank()) throw new IllegalArgumentException("Укажите название задания");
        String category = categories.require(KIND, req.category(), g.getCategory());
        if (req.cityId() == null) throw new IllegalArgumentException("Укажите город");
        if (req.address() == null || req.address().isBlank()) throw new IllegalArgumentException("Укажите адрес");
        // без даты и суммы — только у заданий, которые уже такие (импорт: «по договорённости»)
        boolean undated = g.getId() != null && g.getWorkDate() == null && req.workDate() == null;
        boolean noPay = g.getId() != null && g.getPay() == null && req.pay() == null;
        if (req.workDate() == null && !undated) throw new IllegalArgumentException("Укажите дату выполнения");
        LocalDate today = LocalDate.now(BISHKEK);
        if (checkDate && !undated && req.workDate().isBefore(today)) throw new IllegalArgumentException("Дата уже прошла");
        if (checkDate && !undated && req.workDate().isAfter(today.plusDays(60))) {
            throw new IllegalArgumentException("Разовое задание — не дальше чем на 2 месяца вперёд");
        }
        if (!noPay && (req.pay() == null || req.pay() < 1)) throw new IllegalArgumentException("Укажите оплату");
        int peopleCount = req.peopleCount() == null ? 1 : req.peopleCount();
        if (peopleCount < 1 || peopleCount > 999) throw new IllegalArgumentException("Исполнителей — от 1 до 999");
        String phone = UserContactService.normalize(req.phone() != null && !req.phone().isBlank() ? req.phone() : owner.getPhone());
        if (phone == null) throw new IllegalArgumentException("Укажите контактный номер");

        g.setTitle(req.title().trim());
        g.setCategory(category);
        g.setDescription(trim(req.description()));
        g.setCity(cityRepository.findById(req.cityId()).orElseThrow(() -> new ResourceNotFoundException("Город не найден")));
        g.setDistrict(trim(req.district()));
        g.setAddress(composeAddress(req.district(), req.address()));
        g.setWorkDate(req.workDate());
        g.setTimeText(trim(req.timeText()));
        g.setPeopleCount(String.valueOf(peopleCount));
        g.setPay(req.pay());
        g.setPayUnit(req.payUnit() == null ? Gig.PayUnit.TOTAL : req.payUnit());
        g.setUrgent(Boolean.TRUE.equals(req.urgent()));
        g.setPhone(phone);
        g.setRequirements(trim(req.requirements()));
    }

    static String composeAddress(String district, String address) {
        String d = trim(district), a = trim(address);
        if (d == null) return a;
        if (a == null) return d;
        return a.toLowerCase(Locale.ROOT).contains(d.toLowerCase(Locale.ROOT)) ? a : d + ", " + a;
    }

    private static void setStatus(Gig g, Gig.Status s, String comment) {
        g.setStatus(s);
        g.setIsActive(s.visible());
        g.setStatusComment(comment == null || comment.isBlank() ? null : comment.trim());
    }

    private static void requireComment(String comment, String message) {
        if (comment == null || comment.isBlank()) throw new IllegalArgumentException(message);
    }

    private Map<String, Object> snapshot(Gig g) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Название", g.getTitle());
        m.put("Категория", categories.title(KIND, g.getCategory()));
        m.put("Описание", g.getDescription());
        m.put("Город", g.getCity() == null ? null : g.getCity().getNameRu());
        m.put("Район", g.getDistrict());
        m.put("Адрес", g.getAddress());
        m.put("Дата", g.getWorkDate());
        m.put("Время", g.getTimeText());
        m.put("Исполнителей", g.getPeopleCount());
        m.put("Оплата", g.getPay());
        m.put("За", g.getPayUnit());
        m.put("Срочно", g.getUrgent());
        m.put("Телефон", g.getPhone());
        m.put("Требования", g.getRequirements());
        return m;
    }

    private GigView view(Gig g) {
        List<HistoryItem> history = auditRepository.findAll(
                        (root, q, cb) -> cb.and(cb.equal(root.get("entityType"), "GIG"), cb.equal(root.get("entityId"), g.getId())),
                        Sort.by(Sort.Direction.DESC, "createdAt"))
                .stream().map(a -> new HistoryItem(a.getCreatedAt(), a.getAdminEmail(), a.getAction(), a.getSummary(), a.getChanges()))
                .toList();
        return new GigView(row(g, media.contactCounts(KIND, List.of(g.getId())), resumes.adminNames()),
                g.getCity() == null ? null : g.getCity().getId(), g.getDistrict(), g.getAddress(), g.getDescription(),
                g.getRequirements(), g.getTimeText(), g.getPeopleCount(), Boolean.TRUE.equals(g.getUrgent()), g.getPhone(),
                g.getStatusComment(), g.getConsentMethod(), media.photos(KIND, g.getId()), history);
    }

    private GigRow row(Gig g, Map<Long, Long> counts, Map<Long, String> names) {
        return new GigRow(g.getId(), g.getTitle(), g.getCategory(),
                categories.title(KIND, g.getCategory()), g.getCity() == null ? null : g.getCity().getNameRu(), g.getWorkDate(),
                g.getPay(), g.getPayUnit(), g.getStatus(), Boolean.TRUE.equals(g.getIsActive()), counts.getOrDefault(g.getId(), 0L),
                OperatorPeopleService.person(g.getUser()), g.getCreatedByAdminId(),
                g.getCreatedByAdminId() == null ? null : names.get(g.getCreatedByAdminId()), g.getCreatedAt());
    }

    private Gig gig(Long id) {
        return gigRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Задание не найдено"));
    }

    static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
