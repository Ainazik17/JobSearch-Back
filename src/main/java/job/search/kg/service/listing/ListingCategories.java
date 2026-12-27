package job.search.kg.service.listing;

import job.search.kg.entity.Admin;
import job.search.kg.entity.ListingCategory;
import job.search.kg.entity.ListingPhoto.Kind;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.GigRepository;
import job.search.kg.repo.ListingCategoryRepository;
import job.search.kg.repo.WorkerOfferRepository;
import job.search.kg.service.staff.AuditService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Категории разовых заданий и услуг — одни для админки, приложения и бота. Ведёт администратор. */
@Service
@RequiredArgsConstructor
public class ListingCategories {

    private static final long CACHE_MS = 30_000;

    private final ListingCategoryRepository repository;
    private final GigRepository gigRepository;
    private final WorkerOfferRepository offerRepository;
    private final AuditService audit;

    private record Cache(List<Item> items, long loadedAt) {
    }

    /** Названия нужны в каждой строке ленты — не ходим за ними в базу по одному */
    private volatile Cache cache;

    public record Item(Long id, Kind kind, String code, String title, boolean active) {
    }

    public record AdminItem(Long id, Kind kind, String code, String title, boolean active, long used) {
    }

    // ---------- Чтение ----------

    /** Все категории раздела, включая скрытые */
    public List<Item> all(Kind kind) {
        return items().stream().filter(i -> i.kind() == kind).toList();
    }

    /** То, что видит пользователь приложения */
    public List<Item> active(Kind kind) {
        return all(kind).stream().filter(Item::active).toList();
    }

    public String title(Kind kind, String code) {
        return code == null ? null : all(kind).stream().filter(i -> i.code().equals(code)).map(Item::title).findFirst().orElse(null);
    }

    /**
     * Проверить выбранную категорию.
     * @param current категория, которая уже стоит у объявления: её можно оставить, даже если категорию скрыли
     */
    public String require(Kind kind, String code, String current) {
        if (code == null || code.isBlank()) throw new IllegalArgumentException("Выберите категорию");
        if (code.equals(current)) return code;
        return active(kind).stream().map(Item::code).filter(code::equals).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Такой категории нет — выберите другую"));
    }

    private List<Item> items() {
        Cache c = cache;
        if (c == null || System.currentTimeMillis() - c.loadedAt() > CACHE_MS) {
            c = new Cache(repository.findAllByOrderBySortOrderAscIdAsc().stream()
                    .map(x -> new Item(x.getId(), x.getKind(), x.getCode(), x.getTitle(), Boolean.TRUE.equals(x.getIsActive())))
                    .toList(), System.currentTimeMillis());
            cache = c;
        }
        return c.items();
    }

    // ---------- Управление (администратор) ----------

    @Transactional(readOnly = true)
    public List<AdminItem> adminList() {
        return repository.findAllByOrderBySortOrderAscIdAsc().stream().map(this::view).toList();
    }

    @Transactional
    public AdminItem create(Kind kind, String title, Boolean active, Admin by) {
        if (kind == null) throw new IllegalArgumentException("Выберите раздел: разовые работы или услуги");
        ListingCategory c = new ListingCategory();
        c.setKind(kind);
        c.setTitle(checkTitle(kind, title, null));
        c.setCode("C" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT));
        c.setIsActive(active == null || active);
        // новая — в конец списка, но перед «Другие…»
        c.setSortOrder(repository.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(x -> x.getKind() == kind && !"OTHER".equals(x.getCode()))
                .mapToInt(ListingCategory::getSortOrder).max().orElse(0) + 10);
        repository.save(c);
        changed(by, "CATEGORY_CREATE", c, "добавлена");
        return view(c);
    }

    @Transactional
    public AdminItem update(Long id, String title, Boolean active, Admin by) {
        ListingCategory c = category(id);
        String was = c.getTitle();
        if (title != null) c.setTitle(checkTitle(c.getKind(), title, id));
        if (active != null) c.setIsActive(active);
        repository.save(c);
        changed(by, "CATEGORY_UPDATE", c, (was.equals(c.getTitle()) ? "" : "переименована из «" + was + "», ")
                + (Boolean.TRUE.equals(c.getIsActive()) ? "показывается" : "скрыта"));
        return view(c);
    }

    @Transactional
    public void delete(Long id, Admin by) {
        ListingCategory c = category(id);
        long used = used(c);
        if (used > 0) {
            throw new ConflictException("Удалить нельзя: объявлений в категории — " + used + ". Можно её скрыть");
        }
        repository.delete(c);
        changed(by, "CATEGORY_DELETE", c, "удалена");
    }

    private void changed(Admin by, String action, ListingCategory c, String what) {
        audit.log(by, action, "LISTING_CATEGORY", c.getId(),
                (c.getKind() == Kind.GIG ? "Разовые работы" : "Услуги") + ", категория «" + c.getTitle() + "»: " + what);
        AfterCommit.run(() -> cache = null);
    }

    private String checkTitle(Kind kind, String title, Long selfId) {
        String t = title == null ? "" : title.trim();
        if (t.isEmpty()) throw new IllegalArgumentException("Напишите название категории");
        if (t.length() > 100) throw new IllegalArgumentException("Название — не длиннее 100 символов");
        boolean exists = repository.findAllByOrderBySortOrderAscIdAsc().stream()
                .anyMatch(x -> x.getKind() == kind && !Objects.equals(x.getId(), selfId) && x.getTitle().equalsIgnoreCase(t));
        if (exists) throw new ConflictException("Категория с таким названием уже есть");
        return t;
    }

    private long used(ListingCategory c) {
        return c.getKind() == Kind.GIG ? gigRepository.countByCategory(c.getCode()) : offerRepository.countByCategory(c.getCode());
    }

    private AdminItem view(ListingCategory c) {
        return new AdminItem(c.getId(), c.getKind(), c.getCode(), c.getTitle(), Boolean.TRUE.equals(c.getIsActive()), used(c));
    }

    private ListingCategory category(Long id) {
        return repository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Категория не найдена"));
    }
}
