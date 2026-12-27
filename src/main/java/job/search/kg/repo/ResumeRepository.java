package job.search.kg.repo;

import job.search.kg.entity.Resume;
import job.search.kg.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ResumeRepository extends JpaRepository<Resume, Long>, JpaSpecificationExecutor<Resume> {

    List<Resume> findByUser(User user);

    /** Телефоны из резюме пользователя, свежие первыми */
    @Query("SELECT r.phone FROM Resume r WHERE r.user.id = :userId AND r.phone IS NOT NULL ORDER BY r.createdAt DESC")
    List<String> findLatestPhone(@Param("userId") Long userId);

    Long countByIsActive(Boolean isActive);

    Optional<Resume> findFirstByUserIdOrderByCreatedAtAsc(Long userId);
    /**
     * Найти активные резюме по подкатегории и городу
     * Используется для отправки уведомлений о новых вакансиях
     */
    @Query("SELECT r FROM Resume r " +
            "WHERE r.subcategory.id = :subcategoryId " +
            "AND r.city.id = :cityId " +
            "AND r.isActive = true")
    List<Resume> findBySubcategoryIdAndCityIdAndIsActiveTrue(
            @Param("subcategoryId") Integer subcategoryId,
            @Param("cityId") Integer cityId
    );

    List<Resume> findByUserAndIsActiveTrue(User user);

    @Query("SELECT r FROM Resume r JOIN FETCH r.user WHERE r.id = :id")
    Optional<Resume> findByIdWithUser(@Param("id") Long id);


    // ---------- Модерация ----------
    List<Resume> findByModerationStatusOrderByCreatedAtAsc(Resume.ModerationStatus status);

    List<Resume> findByIsActiveTrue();

    // ---------- Сколько объявлений в категориях и профессиях ----------
    long countByCategoryId(Integer categoryId);

    long countBySubcategoryId(Integer subcategoryId);

    @Query("SELECT r.category.id, COUNT(r) FROM Resume r GROUP BY r.category.id")
    List<Object[]> countByCategories();

    @Query("SELECT r.subcategory.id, COUNT(r) FROM Resume r GROUP BY r.subcategory.id")
    List<Object[]> countBySubcategories();
}
