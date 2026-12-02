package job.search.kg.repo;

import job.search.kg.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    /** Получатели рассылки: все незаблокированные */
    @org.springframework.data.jpa.repository.Query("SELECT u.telegramId FROM User u WHERE u.isBanned = false AND u.telegramId IS NOT NULL")
    java.util.List<Long> findBroadcastRecipients();

    /** Получатели рассылки с активным тарифом */
    @org.springframework.data.jpa.repository.Query("SELECT DISTINCT s.user.telegramId FROM Subscription s WHERE s.isActive = true AND s.endDate > :now AND s.user.isBanned = false")
    java.util.List<Long> findProRecipients(@org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now);

    Optional<User> findByTelegramId(Long telegramId);

    /** Строка пользователя под блокировкой: сериализует активацию/продление PRO одного пользователя */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") Long id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT u FROM User u WHERE u.telegramId = :tg")
    Optional<User> findByTelegramIdForUpdate(@org.springframework.data.repository.query.Param("tg") Long telegramId);

    /** Сколько приглашённых этим пользователем хоть раз оплатили PRO */
    @org.springframework.data.jpa.repository.Query("SELECT COUNT(DISTINCT p.user.id) FROM Payment p WHERE p.user.referrer = :referrer AND p.status = job.search.kg.entity.Payment.PaymentStatus.SUCCESS AND p.planType IS NOT NULL")
    long countPayingReferrals(@org.springframework.data.repository.query.Param("referrer") User referrer);

    /** Сколько оплат PRO приглашёнными этим пользователем подтверждено после since (всплеск = признак накрутки) */
    @org.springframework.data.jpa.repository.Query("SELECT COUNT(p) FROM Payment p WHERE p.user.referrer = :referrer AND p.status = job.search.kg.entity.Payment.PaymentStatus.SUCCESS AND p.planType IS NOT NULL AND p.completedAt > :since")
    long countReferralPaymentsSince(@org.springframework.data.repository.query.Param("referrer") User referrer,
                                    @org.springframework.data.repository.query.Param("since") java.time.LocalDateTime since);

    Long countByReferrer(User referrer);

    /** Обязательства: всего выводимых и подарочных баллов на балансах */
    @org.springframework.data.jpa.repository.Query("SELECT COALESCE(SUM(u.balance), 0), COALESCE(SUM(u.giftBalance), 0), " +
            "SUM(CASE WHEN u.balance > 0 THEN 1 ELSE 0 END) FROM User u")
    List<Object[]> sumBalances();

    Optional<User> findByReferralCode(String referralCode);

    boolean existsByTelegramId(Long telegramId);

    boolean existsByPhone(String phone);

    Optional<User> findByUsername(String username);
}
