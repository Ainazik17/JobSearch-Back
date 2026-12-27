package job.search.kg.service.listing;

import job.search.kg.entity.Admin;
import job.search.kg.entity.ListingCategory;
import job.search.kg.entity.ListingPhoto.Kind;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.repo.GigRepository;
import job.search.kg.repo.ListingCategoryRepository;
import job.search.kg.repo.WorkerOfferRepository;
import job.search.kg.service.staff.AuditService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Категории разовых работ и услуг, которыми управляет администратор */
class ListingCategoriesTest {

    private final ListingCategoryRepository repo = mock(ListingCategoryRepository.class);
    private final GigRepository gigs = mock(GigRepository.class);
    private final ListingCategories categories = new ListingCategories(repo, gigs, mock(WorkerOfferRepository.class), mock(AuditService.class));
    private final Admin admin = Admin.builder().id(1L).email("a@x.kg").role(Admin.AdminRole.ADMIN).isActive(true).build();
    private final List<ListingCategory> rows = new ArrayList<>();

    @BeforeEach
    void setUp() {
        row(1L, "LOADERS", "Грузчики", 10);
        row(2L, "OTHER", "Другие задания", 100000);
        when(repo.findAllByOrderBySortOrderAscIdAsc()).thenAnswer(i -> List.copyOf(rows));
        when(repo.findById(any())).thenAnswer(i -> rows.stream().filter(r -> r.getId().equals(i.getArgument(0))).findFirst());
        when(repo.save(any())).thenAnswer(i -> {
            ListingCategory c = i.getArgument(0);
            if (c.getId() == null) {
                c.setId(9L);
                rows.add(c);
            }
            return c;
        });
    }

    private void row(Long id, String code, String title, int sort) {
        ListingCategory c = new ListingCategory();
        c.setId(id);
        c.setKind(Kind.GIG);
        c.setCode(code);
        c.setTitle(title);
        c.setSortOrder(sort);
        rows.add(c);
    }

    @Test
    void newCategoryGoesBeforeOtherAndIsUsableAtOnce() {
        assertEquals(2, categories.active(Kind.GIG).size()); // прогреваем кеш
        var c = categories.create(Kind.GIG, "  Присмотр за детьми ", null, admin);
        assertEquals("Присмотр за детьми", c.title());
        assertEquals(20, rows.get(2).getSortOrder());
        assertTrue(c.code().length() <= 30);
        assertEquals(c.code(), categories.require(Kind.GIG, c.code(), null));
        assertThrows(IllegalArgumentException.class, () -> categories.require(Kind.SERVICE, c.code(), null));
    }

    @Test
    void duplicateAndBlankTitlesRejected() {
        assertThrows(ConflictException.class, () -> categories.create(Kind.GIG, "грузчики", null, admin));
        assertThrows(IllegalArgumentException.class, () -> categories.create(Kind.GIG, " ", null, admin));
    }

    @Test
    void hiddenCategoryNotOfferedButStaysOnOldListing() {
        categories.update(1L, null, false, admin);
        assertThrows(IllegalArgumentException.class, () -> categories.require(Kind.GIG, "LOADERS", null));
        assertEquals("LOADERS", categories.require(Kind.GIG, "LOADERS", "LOADERS"));
        assertEquals("Грузчики", categories.title(Kind.GIG, "LOADERS"));
    }

    @Test
    void usedCategoryCannotBeDeleted() {
        when(gigs.countByCategory("LOADERS")).thenReturn(3L);
        ConflictException e = assertThrows(ConflictException.class, () -> categories.delete(1L, admin));
        assertTrue(e.getMessage().contains("3") && e.getMessage().length() <= 100); // админка длиннее не показывает
        verify(repo, never()).delete(any());
        categories.delete(2L, admin);
        verify(repo).delete(rows.get(1));
        assertEquals(Optional.empty(), Optional.ofNullable(categories.title(Kind.GIG, null)));
    }
}
