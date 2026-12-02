package job.search.kg.repo;

import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PointsTransactionRepository extends JpaRepository<PointsTransaction, Long> {

    List<PointsTransaction> findByUserOrderByCreatedAtDesc(User user);

    boolean existsByTypeAndRelatedId(PointsTransaction.TransactionType type, Long relatedId);

    @Query("SELECT COALESCE(SUM(pt.amount), 0) FROM PointsTransaction pt WHERE pt.user = :user AND pt.type IN :types")
    Integer sumByUserAndTypes(@org.springframework.data.repository.query.Param("user") User user,
                              @org.springframework.data.repository.query.Param("types") java.util.Collection<PointsTransaction.TransactionType> types);

    org.springframework.data.domain.Page<PointsTransaction> findByTypeInOrderByCreatedAtDesc(
            java.util.Collection<PointsTransaction.TransactionType> types, org.springframework.data.domain.Pageable pageable);

    org.springframework.data.domain.Page<PointsTransaction> findByTypeInAndUserOrderByCreatedAtDesc(
            java.util.Collection<PointsTransaction.TransactionType> types, User user, org.springframework.data.domain.Pageable pageable);

    java.util.Optional<PointsTransaction> findFirstByTypeAndRelatedId(PointsTransaction.TransactionType type, Long relatedId);

    /** Реферальные баллы на удержании: начислены недавно, возврат платежа ещё возможен */
    @Query("SELECT COALESCE(SUM(pt.amount), 0) FROM PointsTransaction pt WHERE pt.user = :user " +
            "AND pt.type = job.search.kg.entity.PointsTransaction.TransactionType.REFERRAL_PRO AND pt.createdAt > :since")
    Integer sumReferralSince(@org.springframework.data.repository.query.Param("user") User user,
                             @org.springframework.data.repository.query.Param("since") java.time.LocalDateTime since);

    /** Сумма по типу и кошельку за период (для финансовой статистики) */
    @Query("SELECT pt.type, pt.wallet, COALESCE(SUM(pt.amount), 0), COUNT(pt) FROM PointsTransaction pt " +
            "WHERE pt.createdAt >= :from AND pt.createdAt < :to GROUP BY pt.type, pt.wallet")
    List<Object[]> sumByTypeAndWallet(@org.springframework.data.repository.query.Param("from") java.time.LocalDateTime from,
                                      @org.springframework.data.repository.query.Param("to") java.time.LocalDateTime to);

    @Query("SELECT COALESCE(SUM(pt.amount), 0) FROM PointsTransaction pt WHERE pt.type = " +
            "job.search.kg.entity.PointsTransaction.TransactionType.REFERRAL_PRO AND pt.createdAt > :since")
    Long sumAllReferralSince(@org.springframework.data.repository.query.Param("since") java.time.LocalDateTime since);

    @Query("SELECT COALESCE(SUM(pt.amount), 0) FROM PointsTransaction pt WHERE pt.amount > 0")
    Integer getTotalEarned();

    @Query("SELECT COALESCE(SUM(ABS(pt.amount)), 0) FROM PointsTransaction pt WHERE pt.amount < 0")
    Integer getTotalSpent();
}