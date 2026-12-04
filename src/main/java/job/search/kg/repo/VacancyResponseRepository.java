package job.search.kg.repo;

import job.search.kg.entity.VacancyResponse;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface VacancyResponseRepository extends JpaRepository<VacancyResponse, Long> {
    boolean existsByVacancyIdAndResumeId(Long vacancyId, Long resumeId);

    List<VacancyResponse> findByVacancyIdOrderByCreatedAtDesc(Long vacancyId);

    @org.springframework.data.jpa.repository.Query("SELECT r.vacancy.id, COUNT(r) FROM VacancyResponse r WHERE r.vacancy.id IN :ids GROUP BY r.vacancy.id")
    List<Object[]> countByVacancyIds(@org.springframework.data.repository.query.Param("ids") java.util.Collection<Long> ids);
}
