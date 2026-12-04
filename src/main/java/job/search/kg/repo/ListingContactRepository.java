package job.search.kg.repo;

import job.search.kg.entity.ListingContact;
import job.search.kg.entity.ListingPhoto;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface ListingContactRepository extends JpaRepository<ListingContact, Long> {

    @Query("SELECT c FROM ListingContact c JOIN FETCH c.user WHERE c.kind = :kind AND c.listingId = :id ORDER BY c.lastAt DESC")
    List<ListingContact> findFor(@Param("kind") ListingPhoto.Kind kind, @Param("id") Long listingId);

    @Query("SELECT c.listingId, COUNT(c) FROM ListingContact c WHERE c.kind = :kind AND c.listingId IN :ids GROUP BY c.listingId")
    List<Object[]> countFor(@Param("kind") ListingPhoto.Kind kind, @Param("ids") Collection<Long> ids);

    /** Первое обращение — вставка, повторное — счётчик и время (гонки двух кликов решает уникальный ключ) */
    @Modifying
    @Query(value = """
        INSERT INTO listing_contacts (kind, listing_id, user_id, channel, times, first_at, last_at)
        VALUES (:kind, :listingId, :userId, :channel, 1, :now, :now)
        ON CONFLICT (kind, listing_id, user_id)
        DO UPDATE SET times = listing_contacts.times + 1, last_at = :now, channel = :channel
    """, nativeQuery = true)
    int upsert(@Param("kind") String kind, @Param("listingId") Long listingId, @Param("userId") Long userId,
               @Param("channel") String channel, @Param("now") LocalDateTime now);
}
