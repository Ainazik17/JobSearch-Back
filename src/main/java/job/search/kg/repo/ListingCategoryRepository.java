package job.search.kg.repo;

import job.search.kg.entity.ListingCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ListingCategoryRepository extends JpaRepository<ListingCategory, Long> {

    List<ListingCategory> findAllByOrderBySortOrderAscIdAsc();
}
