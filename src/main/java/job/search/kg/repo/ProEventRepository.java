package job.search.kg.repo;

import job.search.kg.entity.ProEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ProEventRepository extends JpaRepository<ProEvent, Long> {

    long countByEventAndCreatedAtBetween(ProEvent.Type event, LocalDateTime from, LocalDateTime to);

    @Query("select count(distinct e.userId) from ProEvent e where e.event = :event and e.createdAt between :from and :to")
    long countDistinctUsers(@Param("event") ProEvent.Type event, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("select e.planType, count(e) from ProEvent e where e.event = 'PLAN_SELECT' and e.createdAt between :from and :to group by e.planType")
    List<Object[]> countSelectionsByPlan(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
