package job.search.kg.repo;

import job.search.kg.entity.Withdrawal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface WithdrawalRepository extends JpaRepository<Withdrawal, Long> {

    /**
     * Поиск вывода по transactionId
     */
    Optional<Withdrawal> findByTransactionId(String transactionId);

    /**
     * История выводов пользователя
     */
    List<Withdrawal> findByUserTelegramIdOrderByCreatedAtDesc(Long telegramId);

    /**
     * Получение всех выводов со статусом PROCESSING для проверки
     */
    List<Withdrawal> findByStatus(Withdrawal.WithdrawalStatus status);

    Page<Withdrawal> findByStatus(Withdrawal.WithdrawalStatus status, Pageable pageable);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("SELECT w FROM Withdrawal w WHERE w.id = :id")
    Optional<Withdrawal> findByIdForUpdate(@org.springframework.data.repository.query.Param("id") Long id);

    /** Выводы пользователя за период, кроме неудачных/отклонённых */
    @org.springframework.data.jpa.repository.Query("SELECT COUNT(w) FROM Withdrawal w WHERE w.user = :user AND w.createdAt > :since " +
            "AND w.status NOT IN (job.search.kg.entity.Withdrawal.WithdrawalStatus.FAILED, job.search.kg.entity.Withdrawal.WithdrawalStatus.REJECTED)")
    long countRecentByUser(@org.springframework.data.repository.query.Param("user") job.search.kg.entity.User user,
                           @org.springframework.data.repository.query.Param("since") java.time.LocalDateTime since);

    /** Номер получателя уже использовался другим аккаунтом — признак мультиаккаунта */
    @org.springframework.data.jpa.repository.Query("SELECT COUNT(DISTINCT w.user) FROM Withdrawal w WHERE w.recipientPhone = :phone AND w.user <> :user")
    long countOtherUsersWithPhone(@org.springframework.data.repository.query.Param("phone") String phone,
                                  @org.springframework.data.repository.query.Param("user") job.search.kg.entity.User user);

    @org.springframework.data.jpa.repository.Query("SELECT w.status, COUNT(w), COALESCE(SUM(w.amount), 0) FROM Withdrawal w " +
            "WHERE w.createdAt >= :from AND w.createdAt < :to GROUP BY w.status")
    List<Object[]> sumByStatus(@org.springframework.data.repository.query.Param("from") java.time.LocalDateTime from,
                               @org.springframework.data.repository.query.Param("to") java.time.LocalDateTime to);

}
