package job.search.kg.repo;

import job.search.kg.entity.ListingPhoto;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ListingPhotoRepository extends JpaRepository<ListingPhoto, Long> {

    List<ListingPhoto> findByKindAndListingIdOrderBySortOrderAscIdAsc(ListingPhoto.Kind kind, Long listingId);

    long countByKindAndListingId(ListingPhoto.Kind kind, Long listingId);

    @Query("SELECT p FROM ListingPhoto p WHERE p.kind = :kind AND p.listingId IN :ids ORDER BY p.sortOrder, p.id")
    List<ListingPhoto> findAllFor(@Param("kind") ListingPhoto.Kind kind, @Param("ids") Collection<Long> ids);
}
