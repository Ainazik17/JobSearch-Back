package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.entity.ListingPhoto;
import job.search.kg.service.listing.ListingCategories;
import job.search.kg.service.staff.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Категории разовых работ и услуг — только администратор (/api/admin/** в SecurityConfig) */
@RestController
@RequestMapping("/api/admin/listing-categories")
@RequiredArgsConstructor
@Tag(name = "Admin: категории разовых работ и услуг")
public class AdminListingCategoryController {

    private final StaffAccess access;
    private final ListingCategories categories;

    public record CategoryRequest(ListingPhoto.Kind kind, String title, Boolean active) {
    }

    @GetMapping
    public List<ListingCategories.AdminItem> list() {
        return categories.adminList();
    }

    @PostMapping
    public ListingCategories.AdminItem create(@RequestBody CategoryRequest req, Authentication auth) {
        return categories.create(req.kind(), req.title(), req.active(), access.current(auth));
    }

    @PutMapping("/{id}")
    public ListingCategories.AdminItem update(@PathVariable Long id, @RequestBody CategoryRequest req, Authentication auth) {
        return categories.update(id, req.title(), req.active(), access.current(auth));
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id, Authentication auth) {
        categories.delete(id, access.current(auth));
    }
}
