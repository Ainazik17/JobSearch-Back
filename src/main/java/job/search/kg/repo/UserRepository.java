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

    /** Предварительные пользователи с этим номером, ещё не перенесённые на настоящий аккаунт */
    @org.springframework.data.jpa.repository.Query("SELECT u FROM User u WHERE u.phone = :phone AND u.telegramId <= -7000000000000000000 " +
            "AND u.mergedIntoUserId IS NULL")
    List<User> findPlaceholdersByPhone(@org.springframework.data.repository.query.Param("phone") String phone);

    /** Поиск человека для оператора: имя, @ник, телефон, Telegram ID */
    @org.springframework.data.jpa.repository.Query("SELECT u FROM User u WHERE u.mergedIntoUserId IS NULL AND (" +
            "LOWER(CONCAT(COALESCE(u.firstName,''), ' ', COALESCE(u.lastName,''))) LIKE :like OR LOWER(COALESCE(u.username,'')) LIKE :like " +
            "OR (:digits <> '' AND u.phone LIKE CONCAT('%', :digits, '%')) OR u.telegramId = :tg) ORDER BY u.createdAt DESC")
    List<User> searchPeople(@org.springframework.data.repository.query.Param("like") String like,
                            @org.springframework.data.repository.query.Param("digits") String digits,
                            @org.springframework.data.repository.query.Param("tg") Long tg,
                            org.springframework.data.domain.Pageable pageable);

    /** Люди с этим номером в любом формате записи (цифры совпадают) */
    @org.springframework.data.jpa.repository.Query(value = "SELECT * FROM users WHERE merged_into_user_id IS NULL AND " +
            "regexp_replace(COALESCE(phone,''), '\\D', '', 'g') = :digits ORDER BY (telegram_id > -7000000000000000000) DESC, id LIMIT 5",
            nativeQuery = true)
    List<User> findByPhoneDigits(@org.springframework.data.repository.query.Param("digits") String digits);
}
