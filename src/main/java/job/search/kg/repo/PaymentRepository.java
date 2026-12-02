package job.search.kg.repo;

import job.search.kg.entity.Payment;
import job.search.kg.entity.Subscription;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long>, JpaSpecificationExecutor<Payment> {

    Optional<Payment> findByPaymentId(String paymentId);

    /** Платёж под блокировкой: повторный/параллельный webhook ждёт и видит уже SUCCESS */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.paymentId = :paymentId")
    Optional<Payment> findByPaymentIdForUpdate(@Param("paymentId") String paymentId);

    /** Незавершённая оплата того же тарифа — отдаём её ссылку вместо создания дубликата */
    Optional<Payment> findFirstByUserIdAndPlanTypeAndStatusAndCreatedAtAfterAndPaymentUrlIsNotNullOrderByCreatedAtDesc(
            Long userId, Subscription.PlanType planType, Payment.PaymentStatus status, LocalDateTime after);

    List<Payment> findByUserIdAndPlanTypeIsNotNullOrderByCreatedAtDesc(Long userId);

    @Query("SELECT p FROM Payment p WHERE p.planType IS NOT NULL AND p.createdAt BETWEEN :from AND :to")
    List<Payment> findSubscriptionPaymentsBetween(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    List<Payment> findByUserTelegramIdOrderByCreatedAtDesc(Long telegramId);

    List<Payment> findByStatusAndCreatedAtBefore(Payment.PaymentStatus paymentStatus, LocalDateTime thirtyMinutesAgo);

    List<Payment> findByStatusAndCreatedAtBetween(Payment.PaymentStatus status, LocalDateTime from, LocalDateTime to);

    Optional<Payment> findByTransactionId(String transactionId);

    List<Payment> findByCreatedAtBetween(LocalDateTime startDate, LocalDateTime endDate);


    /** Дата первой подтверждённой оплаты PRO пользователем — от неё считаются 12 месяцев реферальных выплат */
    @org.springframework.data.jpa.repository.Query("SELECT MIN(p.completedAt) FROM Payment p WHERE p.user = :user AND p.planType IS NOT NULL " +
            "AND p.status IN (job.search.kg.entity.Payment.PaymentStatus.SUCCESS, job.search.kg.entity.Payment.PaymentStatus.REFUNDED)")
    java.time.LocalDateTime findFirstProPaymentAt(@org.springframework.data.repository.query.Param("user") job.search.kg.entity.User user);
}
