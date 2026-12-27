package job.search.kg.controller.admin;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.Gig;
import job.search.kg.entity.ListingPhoto;
import job.search.kg.entity.WorkerOffer;
import job.search.kg.service.listing.ListingCategories;
import job.search.kg.service.listing.ListingMediaService;
import job.search.kg.service.ops.OperatorGigService;
import job.search.kg.service.ops.OperatorServiceOfferService;
import job.search.kg.service.staff.StaffAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** Разовые задания (ТЗ, п. 6) и услуги (п. 7). Доступно оператору, старшему, администратору. */
@RestController
@RequestMapping("/api/admin/ops")
@RequiredArgsConstructor
@Tag(name = "Admin Ops: разовые задания и услуги")
public class AdminOpsListingsController {

    private final StaffAccess access;
    private final OperatorGigService gigs;
    private final OperatorServiceOfferService services;
    private final ListingCategories categories;

    public record ListingCategoriesResponse(List<CategoryRef> gig, List<CategoryRef> service) {
    }

    @GetMapping("/listing-categories")
    @Operation(summary = "Категории заданий и услуг из ТЗ")
    public ListingCategoriesResponse categories(Authentication auth) {
        access.current(auth);
        return new ListingCategoriesResponse(refs(ListingPhoto.Kind.GIG), refs(ListingPhoto.Kind.SERVICE));
    }

    private List<CategoryRef> refs(ListingPhoto.Kind kind) {
        return categories.all(kind).stream().map(c -> new CategoryRef(c.code(), c.title(), c.active())).toList();
    }

    // ---------- Разовые задания ----------

    @GetMapping("/gigs")
    public Page<GigRow> gigs(@RequestParam(required = false) String q,
                             @RequestParam(required = false) Gig.Status status,
                             @RequestParam(required = false) String category,
                             @RequestParam(required = false) Integer cityId,
                             @RequestParam(required = false) Boolean byOperators,
                             @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
                             Authentication auth) {
        access.current(auth);
        return gigs.list(q, status, category, cityId, byOperators, pageable);
    }

    @GetMapping("/gigs/{id}")
    public GigView gig(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return gigs.get(id);
    }

    @PostMapping("/gigs")
    @Operation(summary = "Создать задание (статус «Новое») от имени заказчика — с его согласия")
    public GigView createGig(@RequestBody GigRequest req, Authentication auth) {
        return gigs.create(req, access.current(auth));
    }

    @PutMapping("/gigs/{id}")
    public GigView updateGig(@PathVariable Long id, @RequestBody GigRequest req, Authentication auth) {
        return gigs.update(id, req, access.current(auth));
    }

    @DeleteMapping("/gigs/{id}")
    @Operation(summary = "Удалить навсегда — старший оператор или администратор")
    public void deleteGig(@PathVariable Long id, Authentication auth) {
        gigs.delete(id, access.current(auth));
    }

    @PostMapping("/gigs/{id}/status")
    @Operation(summary = "PUBLISH / APPROVE / REJECT / EXECUTOR_CHOSEN / IN_PROGRESS / DONE / CANCEL / ARCHIVE / DRAFT / BLOCK / UNBLOCK")
    public GigView gigStatus(@PathVariable Long id, @RequestBody StatusAction action, Authentication auth) {
        return gigs.status(id, action, access.current(auth));
    }

    @PostMapping(value = "/gigs/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public GigView gigPhoto(@PathVariable Long id, @RequestParam("file") MultipartFile file, Authentication auth) throws Exception {
        return gigs.addPhoto(id, file, access.current(auth));
    }

    @DeleteMapping("/gigs/{id}/photos/{photoId}")
    public GigView deleteGigPhoto(@PathVariable Long id, @PathVariable Long photoId, Authentication auth) {
        return gigs.removePhoto(id, photoId, access.current(auth));
    }

    @GetMapping("/gigs/{id}/responses")
    public List<ListingMediaService.Contact> gigResponses(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return gigs.responses(id);
    }

    // ---------- Услуги ----------

    @GetMapping("/services")
    public Page<ServiceRow> services(@RequestParam(required = false) String q,
                                     @RequestParam(required = false) WorkerOffer.Status status,
                                     @RequestParam(required = false) String category,
                                     @RequestParam(required = false) Integer cityId,
                                     @RequestParam(required = false) Boolean byOperators,
                                     @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable,
                                     Authentication auth) {
        access.current(auth);
        return services.list(q, status, category, cityId, byOperators, pageable);
    }

    @GetMapping("/services/{id}")
    public ServiceView service(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return services.get(id);
    }

    @PostMapping("/services")
    @Operation(summary = "Создать карточку услуг (черновик) от имени специалиста или компании — с согласия")
    public ServiceView createService(@RequestBody ServiceRequest req, Authentication auth) {
        return services.create(req, access.current(auth));
    }

    @PutMapping("/services/{id}")
    public ServiceView updateService(@PathVariable Long id, @RequestBody ServiceRequest req, Authentication auth) {
        return services.update(id, req, access.current(auth));
    }

    @DeleteMapping("/services/{id}")
    @Operation(summary = "Удалить навсегда — старший оператор или администратор")
    public void deleteService(@PathVariable Long id, Authentication auth) {
        services.delete(id, access.current(auth));
    }

    @PostMapping("/services/{id}/status")
    @Operation(summary = "PUBLISH / APPROVE / REJECT / PAUSE / ARCHIVE / DRAFT / BLOCK / UNBLOCK")
    public ServiceView serviceStatus(@PathVariable Long id, @RequestBody StatusAction action, Authentication auth) {
        return services.status(id, action, access.current(auth));
    }

    @PostMapping(value = "/services/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ServiceView servicePhoto(@PathVariable Long id, @RequestParam("file") MultipartFile file, Authentication auth) throws Exception {
        return services.addPhoto(id, file, access.current(auth));
    }

    @DeleteMapping("/services/{id}/photos/{photoId}")
    public ServiceView deleteServicePhoto(@PathVariable Long id, @PathVariable Long photoId, Authentication auth) {
        return services.removePhoto(id, photoId, access.current(auth));
    }

    @GetMapping("/services/{id}/requests")
    public List<ListingMediaService.Contact> serviceRequests(@PathVariable Long id, Authentication auth) {
        access.current(auth);
        return services.requests(id);
    }
}
