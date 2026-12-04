package job.search.kg.service.listing;

import job.search.kg.entity.*;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.MinioStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Фото и отклики разовых заданий и услуг.
 * Отклик — человек нажал «Позвонить / WhatsApp / Telegram» или написал автору через бота: так заказчик и оператор
 * видят, кто откликнулся на задание или оставил заявку на услугу.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ListingMediaService {

    public static final int MAX_PHOTOS = 10;
    private static final long MAX_PHOTO_BYTES = 10L * 1024 * 1024;

    private final ListingPhotoRepository photoRepository;
    private final ListingContactRepository contactRepository;
    private final UserRepository userRepository;
    private final GigRepository gigRepository;
    private final WorkerOfferRepository offerRepository;
    private final MinioStorageService storage;

    public record Photo(Long id, String url) {
    }

    public record Contact(Long userId, String name, String username, String phone, String channel, int times,
                          LocalDateTime firstAt, LocalDateTime lastAt) {
    }

    // ---------- Фото ----------

    @Transactional(readOnly = true)
    public List<Photo> photos(ListingPhoto.Kind kind, Long id) {
        return photoRepository.findByKindAndListingIdOrderBySortOrderAscIdAsc(kind, id).stream()
                .map(p -> new Photo(p.getId(), resolve(p.getUrl()))).filter(p -> p.url() != null).toList();
    }

    /** Ссылки на фото для приложения (без id) */
    @Transactional(readOnly = true)
    public List<String> photoUrls(ListingPhoto.Kind kind, Long id) {
        return photos(kind, id).stream().map(Photo::url).toList();
    }

    @Transactional
    public Photo addPhoto(ListingPhoto.Kind kind, Long id, MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Выберите фото");
        String type = file.getContentType() == null ? "" : file.getContentType();
        if (!type.startsWith("image/")) throw new IllegalArgumentException("Нужна фотография");
        if (file.getSize() > MAX_PHOTO_BYTES) throw new IllegalArgumentException("Фото до 10 МБ");
        long count = photoRepository.countByKindAndListingId(kind, id);
        if (count >= MAX_PHOTOS) throw new IllegalArgumentException("Не больше " + MAX_PHOTOS + " фото");
        ListingPhoto p = new ListingPhoto();
        p.setKind(kind);
        p.setListingId(id);
        p.setUrl(storage.uploadListingFile(file, kind.name().toLowerCase(Locale.ROOT), id));
        p.setSortOrder((int) count);
        photoRepository.save(p);
        return new Photo(p.getId(), resolve(p.getUrl()));
    }

    @Transactional
    public void removePhoto(ListingPhoto.Kind kind, Long id, Long photoId) {
        ListingPhoto p = photoRepository.findById(photoId)
                .filter(x -> x.getKind() == kind && x.getListingId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("Фото не найдено"));
        photoRepository.delete(p);
        storage.deleteObjectQuietly(p.getUrl());
    }

    /** Объявление удалено — убираем его фото и отклики */
    @Transactional
    public void purge(ListingPhoto.Kind kind, Long id) {
        List<ListingPhoto> list = photoRepository.findByKindAndListingIdOrderBySortOrderAscIdAsc(kind, id);
        photoRepository.deleteAll(list);
        list.forEach(p -> storage.deleteObjectQuietly(p.getUrl()));
        contactRepository.deleteAll(contactRepository.findFor(kind, id));
    }

    // ---------- Отклики ----------

    /**
     * Человек связался с автором. Своё объявление не считаем. Первый отклик переводит задание
     * из «Активное» в «Есть отклики».
     * @return false — не записано (своё объявление / нет пользователя)
     */
    @Transactional
    public boolean recordContact(ListingPhoto.Kind kind, Long id, Long viewerTelegramId, ListingContact.Channel channel) {
        User viewer = userRepository.findByTelegramId(viewerTelegramId).orElse(null);
        if (viewer == null) return false;
        Long ownerId;
        if (kind == ListingPhoto.Kind.GIG) {
            Gig g = gigRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Задание не найдено"));
            ownerId = g.getUser().getId();
            if (ownerId.equals(viewer.getId())) return false;
            if (g.getStatus() == Gig.Status.ACTIVE) {
                g.setStatus(Gig.Status.HAS_RESPONSES);
                gigRepository.save(g);
            }
        } else {
            WorkerOffer o = offerRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Карточка не найдена"));
            ownerId = o.getUser().getId();
            if (ownerId.equals(viewer.getId())) return false;
        }
        contactRepository.upsert(kind.name(), id, viewer.getId(), channel.name(), LocalDateTime.now());
        return true;
    }

    @Transactional(readOnly = true)
    public List<Contact> contacts(ListingPhoto.Kind kind, Long id) {
        return contactRepository.findFor(kind, id).stream().map(c -> {
            User u = c.getUser();
            String name = (Objects.toString(u.getFirstName(), "") + " " + Objects.toString(u.getLastName(), "")).trim();
            return new Contact(u.getId(), name.isEmpty() ? null : name, u.getUsername(), u.getPhone(),
                    c.getChannel().name(), c.getTimes(), c.getFirstAt(), c.getLastAt());
        }).toList();
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> contactCounts(ListingPhoto.Kind kind, Collection<Long> ids) {
        Map<Long, Long> m = new HashMap<>();
        if (ids.isEmpty()) return m;
        for (Object[] r : contactRepository.countFor(kind, ids)) m.put((Long) r[0], (Long) r[1]);
        return m;
    }

    private String resolve(String key) {
        try {
            return storage.resolveUrl(key);
        } catch (Exception e) {
            return null;
        }
    }
}
