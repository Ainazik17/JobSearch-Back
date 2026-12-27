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
import job.search.kg.service.user.BotWorkerOfferService;
import job.search.kg.service.user.UserContactService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Услуги специалистов и компаний (ТЗ, п. 7). Это карточки «Мои услуги» из приложения (одна на человека):
 * оператор создаёт, правит, публикует (через проверку старшего), блокирует, архивирует; видит заявки, отзывы и рейтинг.
 */
@Service
@RequiredArgsConstructor
public class OperatorServiceOfferService {

    static final List<String> DAYS = List.of("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс");
    private static final ListingPhoto.Kind KIND = ListingPhoto.Kind.SERVICE;

    private final WorkerOfferRepository offerRepository;
    private final CityRepository cityRepository;
    private final DealRepository dealRepository;
    private final AdminAuditRepository auditRepository;
    private final OperatorPeopleService people;
    private final OperatorResumeService resumes; // имена сотрудников
    private final ListingMediaService media;
    private final AuditService audit;
    private final ListingCategories categories;

    @Transactional(readOnly = true)
    public Page<ServiceRow> list(String q, WorkerOffer.Status status, String category, Integer cityId,
                                 Boolean byOperators, Pageable pageable) {
        Specification<WorkerOffer> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (category != null && !category.isBlank()) p.add(cb.equal(root.get("category"), category));
            if (cityId != null) p.add(cb.equal(root.get("city").get("id"), cityId));
            if (Boolean.TRUE.equals(byOperators)) p.add(cb.isNotNull(root.get("createdByAdminId")));
            if (q != null && !q.isBlank()) {
                String s = q.trim().replaceFirst("^[#№@]", "");
                Join<WorkerOffer, User> u = root.join("user", JoinType.LEFT);
                String like = "%" + s.toLowerCase(Locale.ROOT) + "%";
                List<Predicate> or = new ArrayList<>();
                or.add(cb.like(cb.lower(cb.coalesce(root.get("title"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(root.get("displayName"), "")), like));
                or.add(cb.like(cb.lower(root.get("skills")), like));
                or.add(cb.like(cb.lower(cb.coalesce(u.get("firstName"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(u.get("username"), "")), like));
                String digits = s.replaceAll("\\D", "");
                if (digits.length() >= 4) or.add(cb.like(cb.coalesce(root.get("phone"), ""), "%" + digits + "%"));
                if (!digits.isEmpty() && digits.length() <= 15) or.add(cb.equal(root.get("id"), Long.parseLong(digits)));
                p.add(cb.or(or.toArray(new Predicate[0])));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        Page<WorkerOffer> page = offerRepository.findAll(spec, pageable);
        Map<Long, Long> counts = media.contactCounts(KIND, page.getContent().stream().map(WorkerOffer::getId).toList());
        Map<Long, double[]> ratings = ratings(page.getContent().stream().map(o -> o.getUser().getId()).toList());
        Map<Long, String> names = resumes.adminNames();
        return page.map(o -> row(o, counts, ratings, names));
    }

    @Transactional(readOnly = true)
    public ServiceView get(Long id) {
        return view(offer(id));
    }

    @Transactional
    public ServiceView create(ServiceRequest req, Admin by) {
        OperatorResumeService.requireConsent(req.consentMethod(), req.consentConfirmed());
        User owner = people.ownerOf(req.companyId(), req.owner(), by);
        offerRepository.findByUser(owner).ifPresent(o -> {
            throw new ConflictException("У этого человека уже есть карточка услуг №" + o.getId() + " — откройте её и отредактируйте");
        });
        WorkerOffer o = new WorkerOffer();
        o.setUser(owner);
        apply(o, req, owner);
        o.setCreatedByAdminId(by.getId());
        o.setConsentMethod(req.consentMethod());
        o.setConsentConfirmedAt(LocalDateTime.now());
        setStatus(o, WorkerOffer.Status.DRAFT, null);
        offerRepository.save(o);
        audit.log(by, "SERVICE_CREATE", "SERVICE", o.getId(), "«" + o.getTitle() + "», согласие: " + req.consentMethod());
        people.notifyCreated(owner, "карточку услуг «" + o.getTitle() + "»");
        return view(o);
    }

    @Transactional
    public ServiceView update(Long id, ServiceRequest req, Admin by) {
        WorkerOffer o = offer(id);
        Map<String, Object> before = snapshot(o);
        apply(o, req, o.getUser());
        offerRepository.save(o);
        String changes = AuditService.diff(before, snapshot(o));
        if (changes != null) audit.log(by, "SERVICE_UPDATE", "SERVICE", o.getId(), "«" + label(o) + "»", changes);
        return view(o);
    }

    @Transactional
    public ServiceView status(Long id, StatusAction a, Admin by) {
        WorkerOffer o = offer(id);
        WorkerOffer.Status prev = o.getStatus();
        String action = a == null || a.action() == null ? "" : a.action().toUpperCase(Locale.ROOT);
        String comment = a == null ? null : a.comment();
        if (prev == WorkerOffer.Status.BLOCKED && !action.equals("UNBLOCK")) {
            throw new ConflictException("Карточка заблокирована — сначала разблокируйте");
        }
        WorkerOffer.Status next = switch (action) {
            case "PUBLISH", "SUBMIT" -> StaffAccess.isSenior(by) ? WorkerOffer.Status.PUBLISHED : WorkerOffer.Status.PENDING_REVIEW;
            case "APPROVE" -> {
                StaffAccess.requireSenior(by);
                yield WorkerOffer.Status.PUBLISHED;
            }
            case "REJECT" -> {
                StaffAccess.requireSenior(by);
                if (comment == null || comment.isBlank()) throw new IllegalArgumentException("Напишите, что исправить");
                yield WorkerOffer.Status.REJECTED;
            }
            case "BLOCK" -> {
                StaffAccess.requireSenior(by);
                if (comment == null || comment.isBlank()) throw new IllegalArgumentException("Укажите причину блокировки");
                yield WorkerOffer.Status.BLOCKED;
            }
            case "UNBLOCK" -> {
                StaffAccess.requireSenior(by);
                if (prev != WorkerOffer.Status.BLOCKED) throw new ConflictException("Карточка не заблокирована");
                yield WorkerOffer.Status.PAUSED;
            }
            case "PAUSE" -> WorkerOffer.Status.PAUSED;
            case "ARCHIVE" -> WorkerOffer.Status.ARCHIVED;
            case "DRAFT" -> WorkerOffer.Status.DRAFT;
            default -> throw new IllegalArgumentException("Неизвестное действие");
        };
        if (prev == next) return view(o);
        setStatus(o, next, comment);
        offerRepository.save(o);
        audit.log(by, "SERVICE_STATUS", "SERVICE", o.getId(), "«" + label(o) + "»: " + prev + " → " + next
                + (comment != null && !comment.isBlank() ? " (" + comment + ")" : ""));
        return view(o);
    }

    /** Удалить навсегда вместе с фото и заявками. Обычно достаточно скрыть — поэтому только старший */
    @Transactional
    public void delete(Long id, Admin by) {
        StaffAccess.requireSenior(by);
        WorkerOffer o = offer(id);
        media.purge(KIND, id);
        offerRepository.delete(o);
        audit.log(by, "SERVICE_DELETE", "SERVICE", id, "«" + label(o) + "» удалена навсегда");
    }

    @Transactional
    public ServiceView addPhoto(Long id, MultipartFile file, Admin by) throws Exception {
        WorkerOffer o = offer(id);
        media.addPhoto(KIND, id, file);
        audit.log(by, "SERVICE_PHOTO", "SERVICE", id, "«" + label(o) + "»: добавлено фото");
        return view(o);
    }

    @Transactional
    public ServiceView removePhoto(Long id, Long photoId, Admin by) {
        WorkerOffer o = offer(id);
        media.removePhoto(KIND, id, photoId);
        audit.log(by, "SERVICE_PHOTO", "SERVICE", id, "«" + label(o) + "»: удалено фото");
        return view(o);
    }

    @Transactional(readOnly = true)
    public List<ListingMediaService.Contact> requests(Long id) {
        offer(id);
        return media.contacts(KIND, id);
    }

    // ---------- helpers ----------

    private void apply(WorkerOffer o, ServiceRequest req, User owner) {
        if (req.title() == null || req.title().isBlank()) throw new IllegalArgumentException("Укажите название услуги");
        String category = categories.require(KIND, req.category(), o.getCategory());
        if (req.cityId() == null) throw new IllegalArgumentException("Укажите город");
        if (req.price() != null && req.price() < 1) throw new IllegalArgumentException("Стоимость больше нуля или «Договорная»");
        List<String> days = req.days() == null ? List.of() : req.days().stream().filter(DAYS::contains).distinct()
                .sorted(Comparator.comparingInt(DAYS::indexOf)).toList();
        if (days.isEmpty()) throw new IllegalArgumentException("Отметьте дни, когда специалист доступен");
        String phone = UserContactService.normalize(req.phone() != null && !req.phone().isBlank() ? req.phone() : owner.getPhone());
        if (phone == null) throw new IllegalArgumentException("Укажите контактный номер");
        List<String> skills = req.skills() == null ? List.of() : req.skills().stream()
                .filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty() && !s.contains(WorkerOffer.SKILL_SEPARATOR))
                .distinct().toList();
        if (skills.isEmpty()) skills = List.of(req.title().trim());
        String skillsJoined = String.join(WorkerOffer.SKILL_SEPARATOR, skills);
        if (skillsJoined.length() > 1000) throw new IllegalArgumentException("Слишком много навыков");

        o.setTitle(req.title().trim());
        o.setCategory(category);
        o.setAbout(OperatorGigService.trim(req.description()));
        o.setDisplayName(OperatorGigService.trim(req.displayName()));
        o.setCity(cityRepository.findById(req.cityId()).orElseThrow(() -> new ResourceNotFoundException("Город не найден")));
        o.setDistrict(OperatorGigService.trim(req.district()));
        o.setPhone(phone);
        o.setPrice(req.price());
        o.setPriceUnit(req.priceUnit() == null ? WorkerOffer.PriceUnit.VISIT : req.priceUnit());
        o.setExperience(OperatorGigService.trim(req.experience()));
        o.setDays(String.join(",", days));
        o.setScheduleNote(OperatorGigService.trim(req.scheduleNote()));
        o.setSkills(skillsJoined);
    }

    private static void setStatus(WorkerOffer o, WorkerOffer.Status s, String comment) {
        o.setStatus(s);
        o.setIsActive(s == WorkerOffer.Status.PUBLISHED);
        o.setStatusComment(comment == null || comment.isBlank() ? null : comment.trim());
    }

    static String priceText(WorkerOffer o) {
        if (o.getPrice() == null) return "Договорная";
        String unit = o.getPriceUnit() == null ? "" : switch (o.getPriceUnit()) {
            case HOUR -> " / час";
            case VISIT -> " / выезд";
            case SHIFT -> " / смена";
        };
        return String.format(Locale.ROOT, "%,d", o.getPrice()).replace(',', ' ') + " сом" + unit;
    }

    private static String label(WorkerOffer o) {
        return o.getTitle() != null ? o.getTitle() : String.join(", ", BotWorkerOfferService.splitSkills(o.getSkills()));
    }

    private Map<String, Object> snapshot(WorkerOffer o) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Название", o.getTitle());
        m.put("Категория", categories.title(KIND, o.getCategory()));
        m.put("Описание", o.getAbout());
        m.put("Имя / компания", o.getDisplayName());
        m.put("Город", o.getCity() == null ? null : o.getCity().getNameRu());
        m.put("Район", o.getDistrict());
        m.put("Телефон", o.getPhone());
        m.put("Стоимость", priceText(o));
        m.put("Опыт", o.getExperience());
        m.put("Дни", o.getDays());
        m.put("Время", o.getScheduleNote());
        m.put("Навыки", o.getSkills());
        return m;
    }

    private ServiceView view(WorkerOffer o) {
        List<HistoryItem> history = auditRepository.findAll(
                        (root, q, cb) -> cb.and(cb.equal(root.get("entityType"), "SERVICE"), cb.equal(root.get("entityId"), o.getId())),
                        Sort.by(Sort.Direction.DESC, "createdAt"))
                .stream().map(a -> new HistoryItem(a.getCreatedAt(), a.getAdminEmail(), a.getAction(), a.getSummary(), a.getChanges()))
                .toList();
        Long uid = o.getUser().getId();
        List<ReviewRow> reviews = dealRepository.findForWorker(uid).stream()
                .filter(d -> d.getStatus() == Deal.Status.CONFIRMED || d.getStatus() == Deal.Status.PROOF_REVIEW)
                .map(d -> {
                    User e = d.getEmployer();
                    String author = (Objects.toString(e.getFirstName(), "") + " " + Objects.toString(e.getLastName(), "")).trim();
                    return new ReviewRow(d.getId(), author.isEmpty() ? null : author, d.getTitle(), d.getEmployerStars(),
                            d.getEmployerPunctual(), d.getEmployerQuality(), d.getEmployerCommunication(), d.getEmployerText(),
                            d.getStatus().name(), d.getConfirmedAt() != null ? d.getConfirmedAt() : d.getCreatedAt());
                }).toList();
        return new ServiceView(row(o, media.contactCounts(KIND, List.of(o.getId())), ratings(List.of(uid)), resumes.adminNames()),
                o.getCity() == null ? null : o.getCity().getId(), o.getDistrict(), o.getAbout(), o.getPhone(), o.getPrice(),
                o.getPriceUnit(), o.getExperience(),
                o.getDays() == null || o.getDays().isBlank() ? List.of() : List.of(o.getDays().split(",")),
                o.getScheduleNote(), BotWorkerOfferService.splitSkills(o.getSkills()), o.getStatusComment(), o.getConsentMethod(),
                media.photos(KIND, o.getId()), reviews, history);
    }

    private ServiceRow row(WorkerOffer o, Map<Long, Long> counts, Map<Long, double[]> ratings, Map<Long, String> names) {
        User u = o.getUser();
        String name = o.getDisplayName() != null ? o.getDisplayName()
                : (Objects.toString(u.getFirstName(), "") + " " + Objects.toString(u.getLastName(), "")).trim();
        double[] r = ratings.get(u.getId());
        return new ServiceRow(o.getId(), label(o), o.getCategory(),
                categories.title(KIND, o.getCategory()), name.isEmpty() ? null : name,
                o.getCity() == null ? null : o.getCity().getNameRu(), priceText(o), o.getStatus(), Boolean.TRUE.equals(o.getIsActive()),
                counts.getOrDefault(o.getId(), 0L), r == null || Double.isNaN(r[0]) ? null : Math.round(r[0] * 10) / 10.0,
                r == null ? 0 : (int) r[1], OperatorPeopleService.person(u), o.getCreatedByAdminId(),
                o.getCreatedByAdminId() == null ? null : names.get(o.getCreatedByAdminId()), o.getCreatedAt());
    }

    /** userId → [средняя оценка (NaN — без оценок), подтверждённых работ] */
    private Map<Long, double[]> ratings(Collection<Long> userIds) {
        Map<Long, double[]> m = new HashMap<>();
        if (userIds.isEmpty()) return m;
        for (Object[] r : dealRepository.workerStats(new HashSet<>(userIds))) {
            m.put((Long) r[0], new double[]{r[1] == null ? Double.NaN : ((Number) r[1]).doubleValue(), ((Number) r[2]).doubleValue()});
        }
        return m;
    }

    private WorkerOffer offer(Long id) {
        return offerRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Карточка услуг не найдена"));
    }
}
