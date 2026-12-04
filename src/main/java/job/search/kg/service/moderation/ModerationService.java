package job.search.kg.service.moderation;

import job.search.kg.dto.moderation.ModerationDtos.*;
import job.search.kg.dto.ops.OpsDtos.HistoryItem;
import job.search.kg.entity.*;
import job.search.kg.entity.ModerationCase.Decision;
import job.search.kg.entity.ModerationCase.Kind;
import job.search.kg.entity.ModerationCase.TargetType;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.ops.OperatorPeopleService;
import job.search.kg.service.staff.AuditService;
import job.search.kg.service.staff.StaffAccess;
import job.search.kg.telegram.TelegramService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.criteria.Predicate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Единый раздел модерации (ТЗ, п. 11).
 * Жалобы пользователей копятся в одном открытом случае на объект; авто-проверка добавляет подозрительные и дубли.
 * Оператор: «Нарушений нет», «На исправление», «Жалоба необоснованна», «Передать старшему».
 * Старший и админ: ещё «Отклонить» и «Заблокировать» (на срок или бессрочно, можно вместе с автором), снятие блокировки.
 * Каждое решение — в журнале действий у случая и у самого объекта.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ModerationService {

    static final int DAILY_COMPLAINTS_LIMIT = 10;
    static final int HIGH_PRIORITY_COMPLAINTS = 3;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    public static final Map<Complaint.Reason, String> COMPLAINT_TITLE = new EnumMap<>(Map.of(
            Complaint.Reason.FRAUD, "Мошенничество",
            Complaint.Reason.PREPAYMENT, "Просят предоплату",
            Complaint.Reason.FAKE, "Недостоверная информация",
            Complaint.Reason.SPAM, "Спам или дубль",
            Complaint.Reason.OFFENSIVE, "Оскорбления, непристойное",
            Complaint.Reason.OTHER, "Другое"));

    private final ModerationCaseRepository caseRepository;
    private final ComplaintRepository complaintRepository;
    private final UserRepository userRepository;
    private final AdminRepository adminRepository;
    private final AdminAuditRepository auditRepository;
    private final VacancyRepository vacancyRepository;
    private final ResumeRepository resumeRepository;
    private final GigRepository gigRepository;
    private final WorkerOfferRepository offerRepository;
    private final CompanyRepository companyRepository;
    private final ModerationTargets targets;
    private final OperatorPeopleService people;
    private final AuditService audit;
    private final TelegramService telegram;

    // ---------- Жалобы из приложения ----------

    @Transactional
    public ComplaintResult complain(Long telegramId, ComplaintRequest req) {
        if (req == null || req.targetType() == null || req.targetId() == null || req.reason() == null) {
            throw new IllegalArgumentException("Выберите причину жалобы");
        }
        User reporter = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
        ModerationTargets.Info info = targets.info(req.targetType(), req.targetId());
        if (!info.exists()) throw new ResourceNotFoundException("Объявление не найдено");
        if (reporter.getId().equals(info.ownerUserId())) throw new IllegalArgumentException("Это ваше объявление");
        String text = req.text() == null || req.text().isBlank() ? null : req.text().trim();
        if (text != null && text.length() > 1000) text = text.substring(0, 1000);
        if (req.reason() == Complaint.Reason.OTHER && text == null) throw new IllegalArgumentException("Опишите, что не так");
        if (complaintRepository.countByReporterIdAndCreatedAtAfter(reporter.getId(), LocalDateTime.now().minusDays(1)) >= setting("moderation.daily-complaints-limit", DAILY_COMPLAINTS_LIMIT)) {
            throw new IllegalArgumentException("Слишком много жалоб за сутки. Если дело срочное — напишите в поддержку");
        }

        ModerationCase c = caseRepository.findOpenComplaint(req.targetType(), req.targetId()).orElse(null);
        if (c == null) {
            c = new ModerationCase();
            c.setKind(Kind.COMPLAINT);
            c.setTargetType(req.targetType());
            c.setTargetId(req.targetId());
            c.setReason(ModerationRules.COMPLAINTS);
            try {
                c = caseRepository.saveAndFlush(c);
            } catch (DataIntegrityViolationException race) { // одновременно с другой жалобой
                c = caseRepository.findOpenComplaint(req.targetType(), req.targetId()).orElseThrow(() -> race);
            }
        }
        if (complaintRepository.existsByModerationCaseIdAndReporterId(c.getId(), reporter.getId())) {
            return new ComplaintResult(false, "Вы уже пожаловались — модератор проверит");
        }
        Complaint complaint = new Complaint();
        complaint.setModerationCase(c);
        complaint.setReporter(reporter);
        complaint.setReason(req.reason());
        complaint.setText(text);
        complaintRepository.save(complaint);

        c.setComplaintsCount(c.getComplaintsCount() + 1);
        boolean serious = req.reason() == Complaint.Reason.FRAUD || req.reason() == Complaint.Reason.PREPAYMENT;
        if (c.getComplaintsCount() >= setting("moderation.high-priority-complaints", HIGH_PRIORITY_COMPLAINTS) || (serious && c.getComplaintsCount() >= 2)) {
            c.setPriority(ModerationCase.Priority.HIGH);
        }
        c.setDetails(COMPLAINT_TITLE.get(req.reason()) + (text != null ? ": " + text : ""));
        caseRepository.save(c);
        return new ComplaintResult(true, "Спасибо! Модератор проверит объявление");
    }

    // ---------- Список и карточка ----------

    @Transactional(readOnly = true)
    public Page<CaseRow> list(Kind kind, String tab, TargetType targetType, ModerationCase.Priority priority, String q, Pageable pageable) {
        Specification<ModerationCase> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (kind != null) p.add(cb.equal(root.get("kind"), kind));
            if (targetType != null) p.add(cb.equal(root.get("targetType"), targetType));
            if (priority != null) p.add(cb.equal(root.get("priority"), priority));
            switch (tab == null ? "open" : tab) {
                case "escalated" -> p.add(cb.equal(root.get("status"), ModerationCase.Status.ESCALATED));
                case "closed" -> p.add(root.get("status").in(ModerationCase.Status.RESOLVED, ModerationCase.Status.DISMISSED));
                case "all" -> {
                }
                default -> p.add(root.get("status").in(ModerationCase.Status.OPEN, ModerationCase.Status.ESCALATED));
            }
            if (q != null && !q.isBlank()) {
                String digits = q.replaceAll("\\D", "");
                if (!digits.isEmpty() && digits.length() <= 15) {
                    long n = Long.parseLong(digits);
                    p.add(cb.or(cb.equal(root.get("id"), n), cb.equal(root.get("targetId"), n)));
                } else {
                    p.add(cb.like(cb.lower(cb.coalesce(root.get("details"), "")), "%" + q.trim().toLowerCase(Locale.ROOT) + "%"));
                }
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        // важные — сверху, внутри — по свежести
        Pageable sorted = org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                Sort.by(Sort.Order.asc("priority"), Sort.Order.desc("complaintsCount"), Sort.Order.desc("createdAt")));
        Map<Long, String> names = adminNames();
        return caseRepository.findAll(spec, sorted).map(c -> row(c, names));
    }

    @Transactional(readOnly = true)
    public CaseView get(Long id) {
        ModerationCase c = moderationCase(id);
        Map<Long, String> names = adminNames();
        List<ComplaintRow> complaints = complaintRepository.findForCase(c.getId()).stream()
                .map(x -> new ComplaintRow(x.getId(), OperatorPeopleService.person(x.getReporter()), x.getReason(),
                        COMPLAINT_TITLE.get(x.getReason()), x.getText(), x.getCreatedAt())).toList();
        List<CaseRow> related = caseRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(c.getTargetType(), c.getTargetId())
                .stream().filter(o -> !o.getId().equals(c.getId())).map(o -> row(o, names)).toList();
        List<HistoryItem> history = auditRepository.findAll(
                        (root, q, cb) -> cb.or(
                                cb.and(cb.equal(root.get("entityType"), "MODERATION"), cb.equal(root.get("entityId"), c.getId())),
                                cb.and(cb.equal(root.get("entityType"), c.getTargetType().name()), cb.equal(root.get("entityId"), c.getTargetId()))),
                        Sort.by(Sort.Direction.DESC, "createdAt"))
                .stream().map(a -> new HistoryItem(a.getCreatedAt(), a.getAdminEmail(), a.getAction(), a.getSummary(), a.getChanges()))
                .toList();
        return new CaseView(row(c, names), targets.info(c.getTargetType(), c.getTargetId()), complaints, related,
                c.getEscalatedBy() == null ? null : names.get(c.getEscalatedBy()), c.getEscalatedAt(), c.getEscalateComment(),
                c.getDecisionComment(), c.getBlockUntil(), Boolean.TRUE.equals(c.getAuthorBanned()), history);
    }

    @Transactional(readOnly = true)
    public Counts counts() {
        Map<Kind, Long> open = new EnumMap<>(Kind.class);
        for (Object[] r : caseRepository.countOpenByKind()) open.put((Kind) r[0], (Long) r[1]);
        return new Counts(open.getOrDefault(Kind.COMPLAINT, 0L), open.getOrDefault(Kind.SUSPICIOUS, 0L),
                open.getOrDefault(Kind.DUPLICATE, 0L), caseRepository.countEscalated(), pendingReview().size());
    }

    // ---------- Решения ----------

    @Transactional
    public CaseView escalate(Long id, String comment, Admin by) {
        ModerationCase c = moderationCase(id);
        if (c.getStatus() != ModerationCase.Status.OPEN) throw new ConflictException("Случай уже передан старшему или закрыт");
        c.setStatus(ModerationCase.Status.ESCALATED);
        c.setEscalatedBy(by.getId());
        c.setEscalatedAt(LocalDateTime.now());
        c.setEscalateComment(comment == null || comment.isBlank() ? null : comment.trim());
        caseRepository.save(c);
        audit.log(by, "MODERATION_ESCALATE", "MODERATION", c.getId(), label(c) + (c.getEscalateComment() != null ? ": " + c.getEscalateComment() : ""));
        return get(id);
    }

    @Transactional
    public CaseView decide(Long id, DecisionRequest req, Admin by) {
        ModerationCase c = moderationCase(id);
        if (!c.isOpen()) throw new ConflictException("Случай уже закрыт");
        Decision d = req == null ? null : req.decision();
        if (d == null) throw new IllegalArgumentException("Выберите решение");
        String comment = req.comment() == null || req.comment().isBlank() ? null : req.comment().trim();
        boolean senior = StaffAccess.isSenior(by);
        if (c.getStatus() == ModerationCase.Status.ESCALATED && !senior) {
            throw new AccessDeniedException("Случай передан старшему оператору");
        }
        if ((d == Decision.REJECT || d == Decision.BLOCK) && !senior) {
            throw new AccessDeniedException("Отклонить или заблокировать может старший оператор — передайте ему случай");
        }
        if ((d == Decision.FIX || d == Decision.REJECT || d == Decision.BLOCK) && comment == null) {
            throw new IllegalArgumentException("Напишите причину — её увидит автор");
        }
        LocalDateTime until = null;
        if (d == Decision.BLOCK && req.blockDays() != null) {
            if (req.blockDays() < 1 || req.blockDays() > 365) throw new IllegalArgumentException("Срок блокировки — от 1 до 365 дней");
            until = LocalDateTime.now().plusDays(req.blockDays());
        }
        boolean banAuthor = d == Decision.BLOCK && Boolean.TRUE.equals(req.banAuthor()) && c.getTargetType() != TargetType.USER;

        ModerationTargets.Info info = targets.info(c.getTargetType(), c.getTargetId());
        String change = info.exists() ? targets.apply(c.getTargetType(), c.getTargetId(), d, comment, until) : null;
        User owner = info.ownerUserId() == null ? null : userRepository.findById(info.ownerUserId()).orElse(null);
        String banChange = null;
        if (banAuthor && owner != null) {
            banChange = targets.ban(owner, comment, until);
            int hidden = targets.hideAllOf(owner);
            banChange += hidden > 0 ? ", снято с публикации объявлений: " + hidden : "";
        }

        close(c, d, comment, until, banAuthor && owner != null, by);
        String summary = label(c) + ": " + DECISION_TITLE.get(d) + (comment != null ? " (" + comment + ")" : "")
                + (until != null ? ", до " + until.format(DATE) : d == Decision.BLOCK ? ", бессрочно" : "");
        audit.log(by, "MODERATION_" + d.name(), "MODERATION", c.getId(), summary, join(change, banChange));
        if (info.exists() && (change != null || d != Decision.DISMISS)) {
            audit.log(by, "MODERATION_" + d.name(), c.getTargetType().name(), c.getTargetId(), "Модерация №" + c.getId() + ": "
                    + DECISION_TITLE.get(d) + (comment != null ? " (" + comment + ")" : ""), change);
        }
        if (banAuthor && owner != null) {
            audit.log(by, "USER_BLOCK", "USER", owner.getId(), "Модерация №" + c.getId() + ": " + comment, banChange);
        }

        // Остальные открытые случаи по тому же объекту закрываем тем же решением, если объект убран из ленты
        if (d == Decision.REJECT || d == Decision.BLOCK) {
            for (ModerationCase o : caseRepository.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(c.getTargetType(), c.getTargetId())) {
                if (o.getId().equals(c.getId()) || !o.isOpen()) continue;
                close(o, d, "Вместе со случаем №" + c.getId() + ": " + comment, null, false, by);
            }
        }

        notifyOwner(c, d, info, owner, comment, until);
        if (d == Decision.FIX || d == Decision.REJECT || d == Decision.BLOCK) thankReporters(c, info);
        return get(id);
    }

    /** Снять блокировку досрочно (старший / админ) */
    @Transactional
    public CaseView unblock(Long id, Admin by) {
        StaffAccess.requireSenior(by);
        ModerationCase c = moderationCase(id);
        if (c.getDecision() != Decision.BLOCK || c.getBlockLiftedAt() != null) throw new ConflictException("Блокировка уже снята или не ставилась");
        lift(c, by);
        return get(id);
    }

    // ---------- Ожидают проверки публикации ----------

    @Transactional(readOnly = true)
    public List<ReviewItem> pendingReview() {
        Map<Long, String> names = adminNames();
        List<ReviewItem> items = new ArrayList<>();
        for (Resume r : resumeRepository.findByModerationStatusOrderByCreatedAtAsc(Resume.ModerationStatus.PENDING_REVIEW)) {
            items.add(new ReviewItem(TargetType.RESUME, r.getId(), r.getName(), ownerName(r.getUser()),
                    adminName(names, r.getCreatedByAdminId()), r.getModerationComment(), r.getCreatedAt()));
        }
        for (Vacancy v : vacancyRepository.findByModerationStatusOrderByCreatedAtAsc(Vacancy.ModerationStatus.PENDING_REVIEW)) {
            items.add(new ReviewItem(TargetType.VACANCY, v.getId(), v.getTitle(), v.getCompanyName() != null ? v.getCompanyName() : ownerName(v.getUser()),
                    adminName(names, v.getCreatedByAdminId()), v.getModerationComment(), v.getCreatedAt()));
        }
        for (Gig g : gigRepository.findByStatusOrderByCreatedAtAsc(Gig.Status.PENDING_REVIEW)) {
            items.add(new ReviewItem(TargetType.GIG, g.getId(), g.getTitle(), ownerName(g.getUser()),
                    adminName(names, g.getCreatedByAdminId()), g.getStatusComment(), g.getCreatedAt()));
        }
        for (WorkerOffer o : offerRepository.findByStatusOrderByCreatedAtAsc(WorkerOffer.Status.PENDING_REVIEW)) {
            items.add(new ReviewItem(TargetType.SERVICE, o.getId(), o.getTitle() != null ? o.getTitle() : o.getSkills(), ownerName(o.getUser()),
                    adminName(names, o.getCreatedByAdminId()), o.getStatusComment(), o.getCreatedAt()));
        }
        for (Company c : companyRepository.findByStatusOrderByCreatedAtAsc(Company.Status.PENDING_REVIEW)) {
            items.add(new ReviewItem(TargetType.COMPANY, c.getId(), c.getName(), ownerName(c.getUser()),
                    adminName(names, c.getCreatedByAdminId()), c.getStatusComment(), c.getCreatedAt()));
        }
        items.sort(Comparator.comparing(ReviewItem::createdAt, Comparator.nullsLast(Comparator.naturalOrder())));
        return items;
    }

    /** Одобрить публикацию / отправить на исправление / отклонить — старший оператор и админ */
    @Transactional
    public void review(ReviewDecision req, Admin by) {
        StaffAccess.requireSenior(by);
        if (req == null || req.type() == null || req.id() == null || req.decision() == null) throw new IllegalArgumentException("Нет решения");
        Decision d = req.decision();
        if (d != Decision.APPROVE && d != Decision.FIX && d != Decision.REJECT) throw new IllegalArgumentException("Одобрить, на исправление или отклонить");
        String comment = req.comment() == null || req.comment().isBlank() ? null : req.comment().trim();
        if (d != Decision.APPROVE && comment == null) throw new IllegalArgumentException("Напишите причину — её увидит автор");
        ModerationTargets.Info info = targets.info(req.type(), req.id());
        if (!info.exists()) throw new ResourceNotFoundException("Объект уже удалён");
        if (!"PENDING_REVIEW".equals(info.status())) throw new ConflictException("Объект уже не ждёт проверки");
        String change = targets.apply(req.type(), req.id(), d, comment, null);
        audit.log(by, "REVIEW_" + d.name(), req.type().name(), req.id(), "Проверка публикации: " + DECISION_TITLE.get(d)
                + (comment != null ? " (" + comment + ")" : ""), change);
        User owner = info.ownerUserId() == null ? null : userRepository.findById(info.ownerUserId()).orElse(null);
        if (owner != null) {
            String noun = ModerationTargets.noun(req.type());
            String text = switch (d) {
                case APPROVE -> "✅ " + cap(noun) + " «" + info.title() + "» проверен" + ModerationTargets.g(req.type())
                        + " и опубликован" + ModerationTargets.g(req.type()) + ".";
                case FIX -> "✏️ " + cap(noun) + " «" + info.title() + "»: нужно исправить — " + comment
                        + "\nИсправьте в приложении и включите снова — проверим ещё раз.";
                default -> "❌ " + cap(noun) + " «" + info.title() + "» отклонен" + ModerationTargets.g(req.type()) + " модератором: " + comment;
            };
            people.messageOwner(owner, text);
        }
    }

    // ---------- Автоматика ----------

    /** Каждые 30 минут: подозрительные и дублирующиеся объявления → случаи модерации */
    @Scheduled(cron = "0 */30 * * * ?")
    @Transactional
    public void scheduledScan() {
        if (appSettings != null && !appSettings.getBool("moderation.auto-scan")) return;
        scan();
    }

    @Transactional
    public int scan() {
        int created = 0;
        Map<String, Long> vacTitles = new HashMap<>();
        Map<Long, Long> burst = new HashMap<>();
        LocalDateTime dayAgo = LocalDateTime.now().minusDays(1);

        List<Vacancy> vacancies = new ArrayList<>(vacancyRepository.findByIsActiveTrue());
        vacancies.sort(Comparator.comparing(Vacancy::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
        for (Vacancy v : vacancies) {
            String text = join(v.getTitle(), v.getDescription(), v.getSalary(), v.getRequirements(), v.getDuties());
            created += textChecks(TargetType.VACANCY, v.getId(), text);
            if (ModerationRules.vacancySalaryAnomaly(v.getSalaryFrom(), v.getSalaryTo(), v.getSalary())) {
                created += flag(Kind.SUSPICIOUS, TargetType.VACANCY, v.getId(), ModerationRules.SALARY_ANOMALY, "Зарплата: " + v.getSalary());
            }
            created += duplicate(vacTitles, TargetType.VACANCY, v.getId(), v.getUser().getId(), v.getPhone(), v.getTitle(), "вакансия");
            if (v.getCreatedAt() != null && v.getCreatedAt().isAfter(dayAgo)) burst.merge(v.getUser().getId(), 1L, Long::sum);
        }

        Map<String, Long> gigTitles = new HashMap<>();
        List<Gig> gigs = new ArrayList<>(gigRepository.findByIsActiveTrue());
        gigs.sort(Comparator.comparing(Gig::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
        for (Gig g : gigs) {
            created += textChecks(TargetType.GIG, g.getId(), join(g.getTitle(), g.getDescription(), g.getRequirements()));
            if (ModerationRules.gigPayAnomaly(g.getPay(), g.getPayUnit() == null ? null : g.getPayUnit().name())) {
                created += flag(Kind.SUSPICIOUS, TargetType.GIG, g.getId(), ModerationRules.SALARY_ANOMALY, "Оплата: " + g.getPay() + " сом");
            }
            created += duplicate(gigTitles, TargetType.GIG, g.getId(), g.getUser().getId(), g.getPhone(), g.getTitle(), "задание");
            if (g.getCreatedAt() != null && g.getCreatedAt().isAfter(dayAgo)) burst.merge(g.getUser().getId(), 1L, Long::sum);
        }

        Map<String, Long> offerPhones = new HashMap<>();
        Map<Long, Long> offerOwner = new HashMap<>();
        List<WorkerOffer> offers = new ArrayList<>(offerRepository.findByIsActiveTrue());
        offers.sort(Comparator.comparing(WorkerOffer::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
        for (WorkerOffer o : offers) {
            created += textChecks(TargetType.SERVICE, o.getId(), join(o.getTitle(), o.getAbout(), o.getSkills(), o.getExperience()));
            // одна карточка на человека — та же карточка у другого аккаунта с тем же номером похожа на мультиаккаунт
            String key = ModerationRules.phoneKey(o.getPhone());
            if (key != null) {
                Long first = offerPhones.putIfAbsent(key, o.getId());
                offerOwner.putIfAbsent(o.getId(), o.getUser().getId());
                if (first != null && !Objects.equals(offerOwner.get(first), o.getUser().getId())) {
                    created += flag(Kind.DUPLICATE, TargetType.SERVICE, o.getId(), ModerationRules.SAME_PHONE,
                            "Тот же номер, что у карточки услуг №" + first);
                }
            }
        }

        Map<String, Long> resumeKeys = new HashMap<>();
        for (Resume r : resumeRepository.findByIsActiveTrue()) {
            created += textChecks(TargetType.RESUME, r.getId(), join(r.getName(), r.getDescription()));
            String key = r.getUser().getId() + "|" + (r.getSubcategory() == null ? "-" : r.getSubcategory().getId());
            Long first = resumeKeys.putIfAbsent(key, r.getId());
            if (first != null && first < r.getId()) {
                created += flag(Kind.DUPLICATE, TargetType.RESUME, r.getId(), ModerationRules.SAME_TITLE,
                        "У человека уже есть анкета №" + first + " по той же профессии");
            }
        }

        for (Map.Entry<Long, Long> e : burst.entrySet()) {
            if (e.getValue() >= 5) {
                created += flag(Kind.SUSPICIOUS, TargetType.USER, e.getKey(), ModerationRules.BURST,
                        e.getValue() + " вакансий и заданий за сутки");
            }
        }
        if (created > 0) log.info("Moderation scan: {} new case(s)", created);
        return created;
    }

    /** Каждые 15 минут: снимаем истёкшие временные блокировки */
    @Scheduled(cron = "0 */15 * * * ?")
    @Transactional
    public void liftExpiredBlocks() {
        for (ModerationCase c : caseRepository.findBlocksToLift(LocalDateTime.now())) {
            lift(c, null);
        }
    }

    // ---------- helpers ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    private int setting(String key, int fallback) {
        return appSettings == null ? fallback : appSettings.getInt(key);
    }

    private void lift(ModerationCase c, Admin by) {
        String change = targets.unblock(c.getTargetType(), c.getTargetId());
        String banChange = null;
        User owner = targets.owner(c.getTargetType(), c.getTargetId()).orElse(null);
        if (Boolean.TRUE.equals(c.getAuthorBanned()) && owner != null && Boolean.TRUE.equals(owner.getIsBanned())) {
            banChange = targets.unban(owner);
            audit.log(by, "USER_UNBLOCK", "USER", owner.getId(), "Модерация №" + c.getId() + ": блокировка снята", banChange);
        }
        c.setBlockLiftedAt(LocalDateTime.now());
        caseRepository.save(c);
        String who = by == null ? "срок истёк" : "досрочно";
        audit.log(by, "MODERATION_UNBLOCK", "MODERATION", c.getId(), label(c) + ": блокировка снята (" + who + ")", join(change, banChange));
        audit.log(by, "MODERATION_UNBLOCK", c.getTargetType().name(), c.getTargetId(), "Модерация №" + c.getId() + ": блокировка снята (" + who + ")", change);
        if (owner != null) {
            ModerationTargets.Info info = targets.info(c.getTargetType(), c.getTargetId());
            people.messageOwner(owner, c.getTargetType() == TargetType.USER
                    ? "🔓 Блокировка аккаунта снята. Пожалуйста, соблюдайте правила WORK KG."
                    : "🔓 Блокировка снята: " + ModerationTargets.noun(c.getTargetType()) + " «" + info.title()
                    + "». Включите публикацию в приложении, когда будете готовы.");
        }
    }

    private void close(ModerationCase c, Decision d, String comment, LocalDateTime until, boolean authorBanned, Admin by) {
        c.setDecision(d);
        c.setDecisionComment(comment);
        c.setStatus(d == Decision.DISMISS ? ModerationCase.Status.DISMISSED : ModerationCase.Status.RESOLVED);
        c.setResolvedBy(by.getId());
        c.setResolvedAt(LocalDateTime.now());
        if (d == Decision.BLOCK && c.getBlockUntil() == null) c.setBlockUntil(until);
        c.setAuthorBanned(authorBanned);
        caseRepository.save(c);
    }

    private int textChecks(TargetType type, Long id, String text) {
        int n = 0;
        List<String> words = ModerationRules.fraudWords(text);
        if (!words.isEmpty()) n += flag(Kind.SUSPICIOUS, type, id, ModerationRules.FRAUD_WORDS, "Найдено: " + String.join(", ", words));
        List<String> links = ModerationRules.links(text);
        if (!links.isEmpty()) n += flag(Kind.SUSPICIOUS, type, id, ModerationRules.EXTERNAL_LINKS, "Ссылки: " + String.join(" ", links));
        return n;
    }

    /** Тот же заголовок у того же автора или с тем же телефоном — дубль более раннего объявления */
    private int duplicate(Map<String, Long> seen, TargetType type, Long id, Long ownerId, String phone, String title, String noun) {
        String t = ModerationRules.normalizeTitle(title);
        if (t.length() < 3) return 0;
        int n = 0;
        Long byOwner = seen.putIfAbsent("u" + ownerId + "|" + t, id);
        String pk = ModerationRules.phoneKey(phone);
        Long byPhone = pk == null ? null : seen.putIfAbsent("p" + pk + "|" + t, id);
        Long first = byOwner != null ? byOwner : byPhone;
        if (first != null && !first.equals(id)) {
            n += flag(Kind.DUPLICATE, type, id, ModerationRules.SAME_TITLE, "Такое же объявление уже есть: " + noun + " №" + first + " («" + title.trim() + "»)");
        }
        return n;
    }

    /** Новый случай авто-проверки (один на объект и причину — повторно не создаём, даже если отклонён) */
    private int flag(Kind kind, TargetType type, Long id, String reason, String details) {
        if (caseRepository.existsByKindAndTargetTypeAndTargetIdAndReason(kind, type, id, reason)) return 0;
        ModerationCase c = new ModerationCase();
        c.setKind(kind);
        c.setTargetType(type);
        c.setTargetId(id);
        c.setReason(reason);
        c.setDetails(details);
        if (ModerationRules.FRAUD_WORDS.equals(reason)) c.setPriority(ModerationCase.Priority.HIGH);
        caseRepository.save(c);
        return 1;
    }

    private void notifyOwner(ModerationCase c, Decision d, ModerationTargets.Info info, User owner, String comment, LocalDateTime until) {
        if (owner == null) return;
        String noun = ModerationTargets.noun(c.getTargetType());
        String e = ModerationTargets.g(c.getTargetType());
        String what = c.getTargetType() == TargetType.USER ? "Ваш аккаунт" : cap(noun) + " «" + info.title() + "»";
        String text = switch (d) {
            case FIX -> c.getTargetType() == TargetType.USER
                    ? "⚠️ Предупреждение от модератора WORK KG: " + comment
                    : "✏️ " + what + " снят" + e + " с публикации до исправления: " + comment
                    + "\nИсправьте в приложении и включите снова — проверим ещё раз.";
            case REJECT -> "❌ " + what + " отклонен" + e + " модератором: " + comment;
            case BLOCK -> "⛔ " + what + " заблокирован" + e + " модератором" + (until != null ? " до " + until.format(DATE) : "") + ": " + comment
                    + (Boolean.TRUE.equals(c.getAuthorBanned()) && c.getTargetType() != TargetType.USER ? "\nАккаунт тоже заблокирован." : "");
            default -> null;
        };
        if (text != null) people.messageOwner(owner, text);
    }

    private void thankReporters(ModerationCase c, ModerationTargets.Info info) {
        if (c.getKind() != Kind.COMPLAINT) return;
        List<Long> tgs = complaintRepository.findForCase(c.getId()).stream().map(x -> x.getReporter().getTelegramId())
                .filter(t -> t != null && !User.isPlaceholderTelegramId(t)).distinct().toList();
        String text = "🙏 Спасибо за жалобу на «" + info.title() + "». Модератор проверил и принял меры.";
        AfterCommit.run(() -> tgs.forEach(t -> {
            try {
                telegram.sendMessage(t, text);
            } catch (Exception e) {
                log.warn("Complaint thanks not sent to {}: {}", t, e.getMessage());
            }
        }));
    }

    static final Map<Decision, String> DECISION_TITLE = new EnumMap<>(Map.of(
            Decision.APPROVE, "нарушений нет / одобрено",
            Decision.FIX, "на исправление",
            Decision.REJECT, "отклонено",
            Decision.BLOCK, "заблокировано",
            Decision.DISMISS, "необоснованно"));

    private CaseRow row(ModerationCase c, Map<Long, String> names) {
        ModerationTargets.Info i = targets.info(c.getTargetType(), c.getTargetId());
        return new CaseRow(c.getId(), c.getKind(), c.getTargetType(), c.getTargetId(), i.title(), i.status(), i.visible(),
                i.owner() == null ? null : i.owner().name(), c.getReason(),
                ModerationRules.REASON_TITLE.getOrDefault(c.getReason(), c.getReason()), c.getDetails(), c.getStatus(),
                c.getPriority(), c.getComplaintsCount(), c.getDecision(),
                c.getResolvedBy() == null ? null : names.get(c.getResolvedBy()), c.getResolvedAt(), c.getCreatedAt());
    }

    private String label(ModerationCase c) {
        return "№" + c.getId() + " " + ModerationTargets.noun(c.getTargetType()) + " №" + c.getTargetId();
    }

    private Map<Long, String> adminNames() {
        Map<Long, String> m = new HashMap<>();
        adminRepository.findAll().forEach(a -> m.put(a.getId(), a.getName() != null ? a.getName() : a.getEmail()));
        return m;
    }

    private static String adminName(Map<Long, String> names, Long id) {
        return id == null ? null : names.get(id);
    }

    private static String ownerName(User u) {
        if (u == null) return null;
        String n = (Objects.toString(u.getFirstName(), "") + " " + Objects.toString(u.getLastName(), "")).trim();
        return n.isEmpty() ? (u.getUsername() != null ? "@" + u.getUsername() : null) : n;
    }

    private ModerationCase moderationCase(Long id) {
        return caseRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Случай модерации не найден"));
    }

    private static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isBlank()) continue;
            if (sb.length() > 0) sb.append("\n");
            sb.append(p);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String cap(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
