package job.search.kg.service.admin;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import job.search.kg.dto.request.admin.ProGrantRequest;
import job.search.kg.dto.response.admin.pro.AdminProDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.pro.ProPlans;
import job.search.kg.service.user.BotSubscriptionService;
import job.search.kg.telegram.TelegramService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminProService {

    public enum SubStatus { ACTIVE, EXPIRED, ALL }

    private static final List<PointsTransaction.TransactionType> REWARD_TYPES =
            List.of(PointsTransaction.TransactionType.PRO_BONUS, PointsTransaction.TransactionType.REFERRAL_PRO);

    private final SubscriptionRepository subscriptionRepository;
    private final PaymentRepository paymentRepository;
    private final PointsTransactionRepository pointsTransactionRepository;
    private final ProEventRepository proEventRepository;
    private final SubscriptionAdminActionRepository actionRepository;
    private final UserRepository userRepository;
    private final AdminRepository adminRepository;
    private final BotSubscriptionService subscriptionService;
    private final TelegramService telegramService;

    // ---------- Подписки ----------

    /**
     * @param endFrom/endTo     окончание подписки в интервале
     * @param endsWithinDays    активные, которые закончатся в ближайшие N дней
     * @param query             telegramId или username
     */
    @Transactional(readOnly = true)
    public Page<SubscriptionRow> subscriptions(SubStatus status, Subscription.PlanType planType, Subscription.Source source,
                                               LocalDateTime endFrom, LocalDateTime endTo, Integer endsWithinDays,
                                               String query, Pageable pageable) {
        LocalDateTime now = LocalDateTime.now();
        Specification<Subscription> spec = (root, cq, cb) -> {
            List<Predicate> p = new ArrayList<>();
            Join<Subscription, User> user = root.join("user");
            if (status == SubStatus.ACTIVE) {
                p.add(cb.isTrue(root.get("isActive")));
                p.add(cb.greaterThan(root.get("endDate"), now));
            } else if (status == SubStatus.EXPIRED) {
                p.add(cb.or(cb.isFalse(root.get("isActive")), cb.lessThanOrEqualTo(root.get("endDate"), now)));
            }
            if (planType != null) p.add(cb.equal(root.get("planType"), planType));
            if (source != null) p.add(cb.equal(root.get("source"), source));
            if (endFrom != null) p.add(cb.greaterThanOrEqualTo(root.get("endDate"), endFrom));
            if (endTo != null) p.add(cb.lessThanOrEqualTo(root.get("endDate"), endTo));
            if (endsWithinDays != null) {
                p.add(cb.greaterThan(root.get("endDate"), now));
                p.add(cb.lessThanOrEqualTo(root.get("endDate"), now.plusDays(endsWithinDays)));
            }
            addUserQuery(query, user, cb, p);
            return cb.and(p.toArray(new Predicate[0]));
        };
        Pageable sorted = withSort(pageable, Sort.by(Sort.Direction.DESC, "endDate"));
        return subscriptionRepository.findAll(spec, sorted).map(s -> toRow(s, now));
    }

    // ---------- Платежи ----------

    @Transactional(readOnly = true)
    public Page<PaymentRow> payments(Payment.PaymentStatus status, Subscription.PlanType planType,
                                     LocalDateTime from, LocalDateTime to, String query, Pageable pageable) {
        Specification<Payment> spec = (root, cq, cb) -> {
            List<Predicate> p = new ArrayList<>();
            Join<Payment, User> user = root.join("user");
            p.add(cb.isNotNull(root.get("planType")));
            if (status != null) p.add(cb.equal(root.get("status"), status));
            if (planType != null) p.add(cb.equal(root.get("planType"), planType));
            if (from != null) p.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            if (to != null) p.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            addUserQuery(query, user, cb, p);
            return cb.and(p.toArray(new Predicate[0]));
        };
        Pageable sorted = withSort(pageable, Sort.by(Sort.Direction.DESC, "createdAt"));
        return paymentRepository.findAll(spec, sorted).map(this::toRow);
    }

    // ---------- Бонусы ----------

    @Transactional(readOnly = true)
    public Page<BonusRow> bonuses(Long telegramId, Pageable pageable) {
        Page<PointsTransaction> page;
        if (telegramId != null) {
            User user = userRepository.findByTelegramId(telegramId)
                    .orElseThrow(() -> new ResourceNotFoundException("User not found"));
            page = pointsTransactionRepository.findByTypeInAndUserOrderByCreatedAtDesc(REWARD_TYPES, user, pageable);
        } else {
            page = pointsTransactionRepository.findByTypeInOrderByCreatedAtDesc(REWARD_TYPES, pageable);
        }
        Map<Long, Payment> payments = paymentRepository.findAllById(page.getContent().stream()
                        .map(PointsTransaction::getRelatedId).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Payment::getId, Function.identity()));
        return page.map(t -> {
            Payment pay = t.getRelatedId() != null ? payments.get(t.getRelatedId()) : null;
            User u = t.getUser();
            return new BonusRow(t.getId(), t.getCreatedAt(), u.getId(), u.getTelegramId(), u.getUsername(),
                    t.getType(), t.getAmount(), t.getDescription(),
                    pay != null ? pay.getPaymentId() : null, pay != null ? pay.getPlanType() : null);
        });
    }

    // ---------- Статистика ----------

    @Transactional(readOnly = true)
    public Stats stats(LocalDateTime from, LocalDateTime to) {
        LocalDateTime f = from != null ? from : LocalDateTime.of(2000, 1, 1, 0, 0);
        LocalDateTime t = to != null ? to : LocalDateTime.now();
        LocalDateTime now = LocalDateTime.now();

        List<Payment> payments = paymentRepository.findSubscriptionPaymentsBetween(f, t);
        Map<Payment.PaymentStatus, Long> byStatus = payments.stream()
                .collect(Collectors.groupingBy(Payment::getStatus, () -> new EnumMap<>(Payment.PaymentStatus.class), Collectors.counting()));
        List<Payment> success = payments.stream().filter(p -> p.getStatus() == Payment.PaymentStatus.SUCCESS).toList();

        long views = proEventRepository.countByEventAndCreatedAtBetween(ProEvent.Type.PAGE_VIEW, f, t);
        long viewUsers = proEventRepository.countDistinctUsers(ProEvent.Type.PAGE_VIEW, f, t);
        long selections = proEventRepository.countByEventAndCreatedAtBetween(ProEvent.Type.PLAN_SELECT, f, t);
        long selectionUsers = proEventRepository.countDistinctUsers(ProEvent.Type.PLAN_SELECT, f, t);
        Map<Subscription.PlanType, Long> selectionsByPlan = new EnumMap<>(Subscription.PlanType.class);
        for (Object[] row : proEventRepository.countSelectionsByPlan(f, t)) {
            if (row[0] != null) selectionsByPlan.put((Subscription.PlanType) row[0], (Long) row[1]);
        }

        long buyers = success.stream().map(p -> p.getUser().getId()).distinct().count();
        double conversion = viewUsers == 0 ? 0 : Math.round(1000.0 * buyers / viewUsers) / 10.0;

        BigDecimal revenue = success.stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        long renewals = success.stream().filter(p -> Boolean.TRUE.equals(p.getIsRenewal())).count();
        long bonus = success.stream().mapToLong(p -> nz(p.getBonusPoints())).sum();
        long referral = success.stream().mapToLong(p -> nz(p.getReferralPoints())).sum();

        Set<Subscription.PlanType> plans = new LinkedHashSet<>();
        ProPlans.forSale().forEach(p -> plans.add(p.type()));
        payments.forEach(p -> plans.add(p.getPlanType()));
        List<PlanStats> byPlan = plans.stream().map(plan -> {
            List<Payment> ok = success.stream().filter(p -> p.getPlanType() == plan).toList();
            return new PlanStats(plan, ProPlans.title(plan),
                    selectionsByPlan.getOrDefault(plan, 0L),
                    payments.stream().filter(p -> p.getPlanType() == plan).count(),
                    ok.size(),
                    ok.stream().filter(p -> Boolean.TRUE.equals(p.getIsRenewal())).count(),
                    ok.stream().map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
                    ok.stream().mapToLong(p -> nz(p.getBonusPoints())).sum(),
                    ok.stream().mapToLong(p -> nz(p.getReferralPoints())).sum());
        }).toList();

        return new Stats(f, t, views, viewUsers, selections, selectionUsers,
                payments.size(), success.size(),
                byStatus.getOrDefault(Payment.PaymentStatus.FAILED, 0L),
                byStatus.getOrDefault(Payment.PaymentStatus.CANCELED, 0L),
                byStatus.getOrDefault(Payment.PaymentStatus.EXPIRED, 0L),
                byStatus.getOrDefault(Payment.PaymentStatus.PENDING, 0L),
                buyers, conversion, revenue, renewals, success.size() - renewals, bonus, referral,
                subscriptionRepository.countActive(now), subscriptionRepository.countUsersWithOnlyExpired(now),
                byPlan);
    }

    // ---------- Ручные действия ----------

    @Transactional
    public Subscription grant(ProGrantRequest request, String adminEmail) {
        if (request.getPlanType() == null) throw new IllegalArgumentException("planType is required");
        User user;
        if (request.getTelegramId() != null) {
            user = userRepository.findByTelegramId(request.getTelegramId())
                    .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        } else if (request.getUsername() != null && !request.getUsername().isBlank()) {
            user = userRepository.findByUsername(request.getUsername().replaceFirst("^@", ""))
                    .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        } else {
            throw new IllegalArgumentException("Either telegramId or username must be provided");
        }
        Admin admin = adminRepository.findByEmail(adminEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Admin not found"));

        int days = request.getDays() != null ? request.getDays() : ProPlans.days(request.getPlanType());
        if (days <= 0 || days > 3660) throw new IllegalArgumentException("days must be 1..3660");

        BotSubscriptionService.Activation a = subscriptionService.extend(
                user, request.getPlanType(), days, Subscription.Source.ADMIN, null, admin);

        SubscriptionAdminAction log = new SubscriptionAdminAction();
        log.setAdminId(admin.getId());
        log.setAdminEmail(adminEmail);
        log.setUserId(user.getId());
        log.setSubscriptionId(a.subscription().getId());
        log.setAction(SubscriptionAdminAction.Action.GRANT);
        log.setPlanType(request.getPlanType());
        log.setDays(days);
        log.setEndDateBefore(a.endDateBefore());
        log.setEndDateAfter(a.endDateAfter());
        log.setReason(request.getReason());
        actionRepository.save(log);

        Long tg = user.getTelegramId();
        String msg = String.format("🎁 Вам выдана подписка WORK KG PRO!\n\nТариф: %s\nДействует до: %s%s",
                ProPlans.title(request.getPlanType()), a.endDateAfter().toLocalDate(),
                request.getReason() != null && !request.getReason().isBlank() ? "\n\nПричина: " + request.getReason() : "");
        AfterCommit.run(() -> telegramService.sendMessage(tg, msg));
        return a.subscription();
    }

    @Transactional
    public void deactivate(Long subscriptionId, String reason, String adminEmail) {
        Subscription sub = subscriptionRepository.findById(subscriptionId)
                .orElseThrow(() -> new ResourceNotFoundException("Subscription not found"));
        Admin admin = adminEmail == null ? null : adminRepository.findByEmail(adminEmail).orElse(null);

        LocalDateTime before = sub.getEndDate();
        sub.setIsActive(false);
        subscriptionRepository.save(sub);

        SubscriptionAdminAction log = new SubscriptionAdminAction();
        log.setAdminId(admin != null ? admin.getId() : null);
        log.setAdminEmail(adminEmail);
        log.setUserId(sub.getUser().getId());
        log.setSubscriptionId(sub.getId());
        log.setAction(SubscriptionAdminAction.Action.DEACTIVATE);
        log.setPlanType(sub.getPlanType());
        log.setEndDateBefore(before);
        log.setReason(reason);
        actionRepository.save(log);
    }

    @Transactional(readOnly = true)
    public Page<ActionRow> actions(Long telegramId, Pageable pageable) {
        Page<SubscriptionAdminAction> page;
        if (telegramId != null) {
            User u = userRepository.findByTelegramId(telegramId)
                    .orElseThrow(() -> new ResourceNotFoundException("User not found"));
            page = actionRepository.findByUserIdOrderByCreatedAtDesc(u.getId(), pageable);
        } else {
            page = actionRepository.findAllByOrderByCreatedAtDesc(pageable);
        }
        Map<Long, Long> tgByUser = userRepository.findAllById(page.getContent().stream()
                        .map(SubscriptionAdminAction::getUserId).filter(Objects::nonNull).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(User::getId, User::getTelegramId));
        return page.map(a -> new ActionRow(a.getId(), a.getCreatedAt(), a.getAdminEmail(), a.getUserId(),
                tgByUser.get(a.getUserId()), a.getSubscriptionId(), a.getAction(), a.getPlanType(), a.getDays(),
                a.getEndDateBefore(), a.getEndDateAfter(), a.getReason()));
    }

    // ---------- Выгрузка CSV ----------

    @Transactional(readOnly = true)
    public String subscriptionsCsv(SubStatus status, Subscription.PlanType planType) {
        StringBuilder sb = new StringBuilder("﻿id;telegramId;username;имя;тариф;источник;начало;окончание;осталось дней;активна;выдал\n");
        subscriptions(status, planType, null, null, null, null, null, PageRequest.of(0, 100_000)).forEach(r ->
                sb.append(csv(r.id(), r.telegramId(), r.username(), r.fullName(), r.planTitle(), r.source(),
                        r.startDate(), r.endDate(), r.daysLeft(), r.active() ? "да" : "нет", r.grantedBy())));
        return sb.toString();
    }

    @Transactional(readOnly = true)
    public String paymentsCsv(Payment.PaymentStatus status, Subscription.PlanType planType, LocalDateTime from, LocalDateTime to) {
        StringBuilder sb = new StringBuilder("﻿paymentId;transactionId;telegramId;username;тариф;сумма;валюта;статус;создан;оплачен;продление;бонус;реферальные;пригласивший;PRO до;причина\n");
        payments(status, planType, from, to, null, PageRequest.of(0, 100_000)).forEach(r ->
                sb.append(csv(r.paymentId(), r.transactionId(), r.telegramId(), r.username(), r.planTitle(), r.amount(),
                        r.currency(), r.status(), r.createdAt(), r.completedAt(),
                        r.renewal() == null ? "" : r.renewal() ? "да" : "нет", r.bonusPoints(), r.referralPoints(),
                        r.referrerTelegramId(), r.subscriptionEndDate(), r.failureReason())));
        return sb.toString();
    }

    // ---------- helpers ----------

    private SubscriptionRow toRow(Subscription s, LocalDateTime now) {
        User u = s.getUser();
        boolean active = Boolean.TRUE.equals(s.getIsActive()) && s.getEndDate().isAfter(now);
        long daysLeft = active ? (Duration.between(now, s.getEndDate()).toHours() + 23) / 24 : 0;
        return new SubscriptionRow(s.getId(), u.getId(), u.getTelegramId(), u.getUsername(), fullName(u),
                s.getPlanType(), ProPlans.title(s.getPlanType()), s.getSource(), s.getStartDate(), s.getEndDate(),
                daysLeft, active, s.getGrantedByAdmin() != null ? s.getGrantedByAdmin().getEmail() : null, s.getPaymentId());
    }

    private PaymentRow toRow(Payment p) {
        User u = p.getUser();
        User ref = u != null ? u.getReferrer() : null;
        return new PaymentRow(p.getId(), p.getPaymentId(), p.getTransactionId(), p.getReceiptNumber(),
                u != null ? u.getId() : null, u != null ? u.getTelegramId() : null, u != null ? u.getUsername() : null,
                p.getPlanType(), p.getPlanType() != null ? ProPlans.title(p.getPlanType()) : null,
                p.getAmount(), p.getCurrency(), p.getStatus(), p.getCreatedAt(), p.getCompletedAt(),
                p.getIsRenewal(), p.getBonusPoints(), p.getReferralPoints(), ref != null ? ref.getTelegramId() : null,
                p.getSubscriptionEndDate(), p.getFailureReason());
    }

    private static void addUserQuery(String query, Join<?, User> user,
                                     jakarta.persistence.criteria.CriteriaBuilder cb, List<Predicate> p) {
        if (query == null || query.isBlank()) return;
        String q = query.trim().replaceFirst("^@", "");
        if (q.matches("\\d+")) {
            p.add(cb.equal(user.get("telegramId"), Long.parseLong(q)));
        } else {
            p.add(cb.like(cb.lower(user.get("username")), "%" + q.toLowerCase() + "%"));
        }
    }

    private static Pageable withSort(Pageable pageable, Sort fallback) {
        return pageable.getSort().isSorted() ? pageable
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), fallback);
    }

    private static String fullName(User u) {
        return ((u.getFirstName() == null ? "" : u.getFirstName()) + " " + (u.getLastName() == null ? "" : u.getLastName())).trim();
    }

    private static long nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static String csv(Object... values) {
        return Arrays.stream(values).map(v -> {
            String s = v == null ? "" : String.valueOf(v);
            return s.contains(";") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
        }).collect(Collectors.joining(";")) + "\n";
    }
}
