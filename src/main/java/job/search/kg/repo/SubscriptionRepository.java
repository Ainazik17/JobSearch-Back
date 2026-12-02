package job.search.kg.repo;

import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SubscriptionRepository extends JpaRepository<Subscription, Long>, JpaSpecificationExecutor<Subscription> {

    /** Действующая подписка с самым поздним концом (старые данные могут содержать несколько активных строк) */
    default Optional<Subscription> findActiveSubscription(User user, LocalDateTime now) {
        return findFirstByUserAndIsActiveTrueAndEndDateAfterOrderByEndDateDesc(user, now);
    }

    Optional<Subscription> findFirstByUserAndIsActiveTrueAndEndDateAfterOrderByEndDateDesc(User user, LocalDateTime now);

    Long countByIsActive(Boolean isActive);

    Optional<Subscription> findFirstByUserIdAndIsActiveTrueOrderByEndDateDesc(Long userId);

    @Modifying
    @Query("UPDATE Subscription s SET s.isActive = false WHERE s.isActive = true AND s.endDate < :currentDate")
    int deactivateExpiredSubscriptions(@Param("currentDate") LocalDateTime currentDate);

    Long countByCreatedAtBetween(LocalDateTime startDate, LocalDateTime endDate);

    /** Истёкшие, но ещё помеченные активными — их переводим в FREE */
    @Query("SELECT s FROM Subscription s JOIN FETCH s.user WHERE s.isActive = true AND s.endDate <= :now")
    List<Subscription> findExpiredStillActive(@Param("now") LocalDateTime now);

    @Query("SELECT COUNT(s) FROM Subscription s WHERE s.isActive = true AND s.endDate > :now")
    long countActive(@Param("now") LocalDateTime now);

    @Query("SELECT COUNT(DISTINCT s.user.id) FROM Subscription s WHERE s.endDate <= :now AND s.user.id NOT IN "
            + "(SELECT a.user.id FROM Subscription a WHERE a.isActive = true AND a.endDate > :now)")
    long countUsersWithOnlyExpired(@Param("now") LocalDateTime now);

}