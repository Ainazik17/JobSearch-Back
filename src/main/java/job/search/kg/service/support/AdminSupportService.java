package job.search.kg.service.support;

import jakarta.persistence.criteria.Predicate;
import job.search.kg.dto.support.SupportDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.MinioStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * Техподдержка со стороны операторов. Каждое действие пишется в журнал support_audit.
 * Операторы (роль SUPPORT) видят только обращения: балансов и других разделов админки у них нет.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminSupportService {

    private final SupportTicketRepository ticketRepository;
    private final SupportMessageRepository messageRepository;
    private final SupportAttachmentRepository attachmentRepository;
    private final SupportAuditRepository auditRepository;
    private final AdminRepository adminRepository;
    private final MinioStorageService storage;
    private final SupportNotifier notifier;
    private final SupportService supportService;
    private final PasswordEncoder passwordEncoder;

    /** Рабочее время для SLA первичного ответа (Asia/Bishkek — часовой пояс приложения) */
    @Value("${support.work-hours.start:9}")
    private int workStart = 9;
    @Value("${support.work-hours.end:21}")
    private int workEnd = 21;
    @Value("${support.sla.first-response-minutes:30}")
    private int firstResponseMinutes = 30;
    @Value("${support.sla.resolve-hours:24}")
    private int resolveHours = 24;

    // ---------- Список и карточка ----------

    @Transactional(readOnly = true)
    public Page<AdminTicketRow> list(SupportTicket.Status status, SupportTicket.Category category, Long assignedId,
                                     Boolean unassigned, String q, Pageable pageable) {
        Specification<SupportTicket> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (category != null) p.add(cb.equal(root.get("category"), category));
            if (assignedId != null) p.add(cb.equal(root.get("assignedTo").get("id"), assignedId));
            if (Boolean.TRUE.equals(unassigned)) p.add(cb.isNull(root.get("assignedTo")));
            if (q != null && !q.isBlank()) {
                String s = q.trim().replaceFirst("^[#№@]", "");
                List<Predicate> or = new ArrayList<>();
                String like = "%" + s.toLowerCase(Locale.ROOT) + "%";
                or.add(cb.like(cb.lower(cb.coalesce(root.get("userName"), "")), like));
                or.add(cb.like(cb.lower(cb.coalesce(root.get("userUsername"), "")), like));
                String digits = s.replaceAll("\\D", "");
                if (!digits.isEmpty()) {
                    or.add(cb.like(cb.coalesce(root.get("userPhone"), ""), "%" + digits + "%"));
                    try {
                        long n = Long.parseLong(digits);
                        or.add(cb.equal(root.get("id"), n));
                        or.add(cb.equal(root.get("user").get("telegramId"), n));
                    } catch (NumberFormatException ignored) {
                    }
                }
                p.add(cb.or(or.toArray(new Predicate[0])));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
        return ticketRepository.findAll(spec, pageable).map(this::row);
    }

    @Transactional
    public AdminTicketView get(Long id, Admin admin) {
        SupportTicket t = ticket(id);
        if (Boolean.TRUE.equals(t.getUnreadForOperator())) {
            t.setUnreadForOperator(false);
            ticketRepository.save(t);
        }
        audit(t, admin, "VIEW", null);
        return view(t);
    }

    // ---------- Действия ----------

    @Transactional
    public AdminTicketView reply(Long id, OperatorReplyRequest req, Admin admin) {
        SupportTicket t = lock(id);
        String text = SupportService.clean(req == null ? null : req.text());
        if (text.isEmpty()) throw new IllegalArgumentException("Напишите ответ");
        LocalDateTime now = LocalDateTime.now();
        SupportMessage m = new SupportMessage();
        m.setTicket(t);
        m.setAuthorType(SupportMessage.Author.OPERATOR);
        m.setAdmin(admin);
        m.setText(text);
        m.setInternal(false);
        m.setCreatedAt(now);
        messageRepository.save(m);

        if (t.getFirstResponseAt() == null) t.setFirstResponseAt(now);
        if (t.getAssignedTo() == null) t.setAssignedTo(admin);
        t.setLastOperatorMessageAt(now);
        t.setUnreadForUser(true);
        t.setUnreadForOperator(false);
        t.setUpdatedAt(now);
        SupportTicket.Status next = req.status() != null ? req.status() : SupportTicket.Status.WAITING_USER;
        audit(t, admin, "REPLY", SupportService.preview(text));
        applyStatus(t, next, admin, false);
        ticketRepository.save(t);
        if (!next.isClosed()) notifier.operatorReplied(t);
        return view(t);
    }

    @Transactional
    public AdminTicketView note(Long id, NoteRequest req, Admin admin) {
        SupportTicket t = lock(id);
        String text = SupportService.clean(req == null ? null : req.text());
        if (text.isEmpty()) throw new IllegalArgumentException("Напишите комментарий");
        SupportMessage m = new SupportMessage();
        m.setTicket(t);
        m.setAuthorType(SupportMessage.Author.OPERATOR);
        m.setAdmin(admin);
        m.setText(text);
        m.setInternal(true);
        m.setCreatedAt(LocalDateTime.now());
        messageRepository.save(m);
        audit(t, admin, "NOTE", SupportService.preview(text));
        return view(t);
    }

    @Transactional
    public AdminTicketView status(Long id, StatusRequest req, Admin admin) {
        if (req == null || req.status() == null) throw new IllegalArgumentException("Выберите статус");
        SupportTicket t = lock(id);
        if (t.getStatus() == req.status()) return view(t);
        String comment = SupportService.clean(req.comment());
        if (req.status() == SupportTicket.Status.REJECTED && comment.isEmpty()) {
            throw new IllegalArgumentException("Укажите причину отклонения — её увидит пользователь");
        }
        if (!comment.isEmpty()) {
            SupportMessage m = new SupportMessage();
            m.setTicket(t);
            m.setAuthorType(SupportMessage.Author.OPERATOR);
            m.setAdmin(admin);
            m.setText(comment);
            m.setInternal(false);
            m.setCreatedAt(LocalDateTime.now());
            messageRepository.save(m);
            t.setUnreadForUser(true);
            if (t.getFirstResponseAt() == null) t.setFirstResponseAt(LocalDateTime.now());
        }
        applyStatus(t, req.status(), admin, true);
        t.setUpdatedAt(LocalDateTime.now());
        ticketRepository.save(t);
        return view(t);
    }

    @Transactional
    public AdminTicketView assign(Long id, AssignRequest req, Admin admin) {
        SupportTicket t = lock(id);
        Admin to = req == null || req.adminId() == null ? null : adminRepository.findById(req.adminId())
                .orElseThrow(() -> new ResourceNotFoundException("Оператор не найден"));
        if (to != null && !Boolean.TRUE.equals(to.getIsActive())) throw new ConflictException("Оператор отключён");
        t.setAssignedTo(to);
        t.setUpdatedAt(LocalDateTime.now());
        ticketRepository.save(t);
        audit(t, admin, "ASSIGN", to == null ? "снято назначение" : to.getName() + " (" + to.getEmail() + ")");
        return view(t);
    }

    private void applyStatus(SupportTicket t, SupportTicket.Status next, Admin admin, boolean audit) {
        SupportTicket.Status prev = t.getStatus();
        if (prev == next) return;
        t.setStatus(next);
        if (next.isClosed()) t.setResolvedAt(LocalDateTime.now());
        else t.setResolvedAt(null);
        if (t.getAssignedTo() == null && next != SupportTicket.Status.NEW) t.setAssignedTo(admin);
        if (audit || prev != next) audit(t, admin, "STATUS", prev + " → " + next);
        switch (next) {
            case IN_PROGRESS -> {
                if (prev == SupportTicket.Status.NEW) notifier.takenInWork(t);
            }
            case RESOLVED -> notifier.resolved(t);
            case REJECTED -> notifier.rejected(t);
            default -> {
            }
        }
    }

    // ---------- Операторы ----------

    @Transactional(readOnly = true)
    public List<OperatorView> operators() {
        return adminRepository.findAll().stream()
                .filter(a -> Boolean.TRUE.equals(a.getIsActive()))
                .map(a -> new OperatorView(a.getId(), a.getEmail(), a.getName(), a.getRole().name(), a.getIsActive()))
                .toList();
    }

    @Transactional
    public OperatorView createOperator(CreateOperatorRequest req, Admin by) {
        if (req == null || req.email() == null || !req.email().contains("@")) throw new IllegalArgumentException("Укажите email");
        if (req.password() == null || req.password().length() < 8) throw new IllegalArgumentException("Пароль — минимум 8 символов");
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        if (adminRepository.findByEmail(email).isPresent()) throw new ConflictException("Такой email уже есть");
        Admin a = Admin.builder()
                .email(email)
                .name(req.name() == null || req.name().isBlank() ? email : req.name().trim())
                .passwordHash(passwordEncoder.encode(req.password()))
                .role(Admin.AdminRole.SUPPORT)
                .isActive(true)
                .createdAt(LocalDateTime.now())
                .build();
        adminRepository.save(a);
        audit(null, by, "CREATE_OPERATOR", email);
        return new OperatorView(a.getId(), a.getEmail(), a.getName(), a.getRole().name(), a.getIsActive());
    }

    @Transactional
    public void setOperatorActive(Long id, boolean active, Admin by) {
        Admin a = adminRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Оператор не найден"));
        if (a.getRole() != Admin.AdminRole.SUPPORT) throw new ConflictException("Можно отключать только операторов поддержки");
        a.setIsActive(active);
        adminRepository.save(a);
        audit(null, by, active ? "ENABLE_OPERATOR" : "DISABLE_OPERATOR", a.getEmail());
    }

    // ---------- Статистика и журнал ----------

    @Transactional(readOnly = true)
    public SupportStats stats() {
        Map<SupportTicket.Status, Long> by = new EnumMap<>(SupportTicket.Status.class);
        for (Object[] r : ticketRepository.countByStatus()) by.put((SupportTicket.Status) r[0], (Long) r[1]);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime monthAgo = now.minusDays(30);
        double avgFirst = ticketRepository.findAnsweredSince(monthAgo).stream()
                .mapToLong(t -> Duration.between(t.getCreatedAt(), t.getFirstResponseAt()).toMinutes())
                .average().orElse(Double.NaN);
        Double avgRating = ticketRepository.avgRatingSince(monthAgo);
        // Просрочка первого ответа: грубая оценка по всем новым без ответа старше SLA (точная — в строках списка)
        long firstOverdue = ticketRepository.countWaitingFirstResponseSince(now.minusMinutes(firstResponseMinutes));
        long resolveOverdue = ticketRepository.countOpenOlderThan(now.minusHours(resolveHours));
        return new SupportStats(by.getOrDefault(SupportTicket.Status.NEW, 0L), by.getOrDefault(SupportTicket.Status.IN_PROGRESS, 0L),
                by.getOrDefault(SupportTicket.Status.WAITING_USER, 0L), by.getOrDefault(SupportTicket.Status.RESOLVED, 0L),
                by.getOrDefault(SupportTicket.Status.REJECTED, 0L), firstOverdue, resolveOverdue,
                Double.isNaN(avgFirst) ? null : Math.round(avgFirst * 10) / 10.0,
                avgRating == null ? null : Math.round(avgRating * 10) / 10.0);
    }

    @Transactional(readOnly = true)
    public Page<AuditView> auditLog(Pageable pageable) {
        return auditRepository.findAllByOrderByCreatedAtDesc(pageable)
                .map(a -> new AuditView(a.getId(), a.getAdminEmail(), a.getAction(),
                        (a.getTicket() != null ? "№" + a.getTicket().getId() + " · " : "") + Objects.toString(a.getDetails(), ""),
                        a.getCreatedAt()));
    }

    // ---------- SLA ----------

    /** Срок первичного ответа: 30 минут рабочего времени с момента обращения */
    LocalDateTime firstResponseDue(LocalDateTime created) {
        LocalDateTime start = created;
        LocalTime t = start.toLocalTime();
        if (t.isBefore(LocalTime.of(workStart, 0))) start = start.toLocalDate().atTime(workStart, 0);
        else if (!t.isBefore(LocalTime.of(workEnd, 0))) start = start.toLocalDate().plusDays(1).atTime(workStart, 0);
        LocalDateTime due = start.plusMinutes(firstResponseMinutes);
        LocalDateTime dayEnd = start.toLocalDate().atTime(workEnd, 0);
        if (due.isAfter(dayEnd)) {
            long rest = Duration.between(dayEnd, due).toMinutes();
            due = start.toLocalDate().plusDays(1).atTime(workStart, 0).plusMinutes(rest);
        }
        return due;
    }

    // ---------- helpers ----------

    private AdminTicketRow row(SupportTicket t) {
        LocalDateTime now = LocalDateTime.now();
        boolean firstOverdue = t.getFirstResponseAt() == null && !t.getStatus().isClosed()
                && now.isAfter(firstResponseDue(t.getCreatedAt()));
        boolean resolveOverdue = !t.getStatus().isClosed() && t.getStatus() != SupportTicket.Status.WAITING_USER
                && now.isAfter(t.getCreatedAt().plusHours(resolveHours));
        Admin a = t.getAssignedTo();
        return new AdminTicketRow(t.getId(), t.getCategory(), SupportService.title(t.getCategory()), t.getStatus(),
                t.getUser().getTelegramId(), t.getUserName(), t.getUserPhone(), t.getUserUsername(),
                a == null ? null : a.getId(), a == null ? null : a.getName(), SupportService.preview(t.getDescription()),
                t.getCreatedAt(), t.getUpdatedAt(), t.getFirstResponseAt(), Boolean.TRUE.equals(t.getUnreadForOperator()),
                firstOverdue, resolveOverdue, t.getRating());
    }

    private AdminTicketView view(SupportTicket t) {
        Map<Long, List<SupportAttachment>> files = supportService.byMessage(t);
        List<MessageView> msgs = messageRepository.findByTicketOrderByCreatedAtAsc(t).stream()
                .map(m -> SupportService.toView(m, files, storage, true)).toList();
        List<AuditView> audit = auditRepository.findByTicketOrderByCreatedAtDesc(t).stream()
                .filter(a -> !"VIEW".equals(a.getAction()))
                .map(a -> new AuditView(a.getId(), a.getAdminEmail(), a.getAction(), a.getDetails(), a.getCreatedAt()))
                .toList();
        return new AdminTicketView(row(t), t.getReopenCount(), t.getRatingComment(), msgs, audit);
    }

    private void audit(SupportTicket t, Admin admin, String action, String details) {
        SupportAudit a = new SupportAudit();
        a.setTicket(t);
        a.setAdmin(admin);
        a.setAdminEmail(admin == null ? null : admin.getEmail());
        a.setAction(action);
        a.setDetails(details == null ? null : (details.length() > 1000 ? details.substring(0, 1000) : details));
        a.setCreatedAt(LocalDateTime.now());
        auditRepository.save(a);
    }

    private SupportTicket ticket(Long id) {
        return ticketRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Обращение не найдено"));
    }

    private SupportTicket lock(Long id) {
        return ticketRepository.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("Обращение не найдено"));
    }

    public Admin currentAdmin(String email) {
        Admin a = adminRepository.findByEmail(email).orElseThrow(() -> new ResourceNotFoundException("Сотрудник не найден"));
        if (!Boolean.TRUE.equals(a.getIsActive())) throw new org.springframework.security.access.AccessDeniedException("Доступ отключён");
        return a;
    }
}
