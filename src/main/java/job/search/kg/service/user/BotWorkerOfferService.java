package job.search.kg.service.user;

import job.search.kg.dto.request.user.UpsertWorkerOfferRequest;
import job.search.kg.dto.response.WorkerOfferResponse;
import job.search.kg.entity.City;
import job.search.kg.entity.User;
import job.search.kg.entity.WorkerOffer;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.CityRepository;
import job.search.kg.repo.UserRepository;
import job.search.kg.repo.WorkerOfferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class BotWorkerOfferService {

    private final WorkerOfferRepository offerRepository;
    private final UserRepository userRepository;
    private final CityRepository cityRepository;
    private final ContactMasking contactMasking;
    private final UserContactService userContactService;
    private final ContactRelayService contactRelayService;
    private final job.search.kg.service.listing.ListingMediaService media;
    private final job.search.kg.repo.DealRepository dealRepository;
    private final job.search.kg.service.moderation.OwnerGuard ownerGuard;
    private final job.search.kg.service.listing.ListingCategories categories;

    /** Создать или обновить «Мои услуги» (одна карточка на пользователя) */
    @Transactional
    public WorkerOfferResponse upsert(Long telegramId, UpsertWorkerOfferRequest req) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
        City city = cityRepository.findById(req.getCityId() != null ? req.getCityId() : 1)
                .orElseThrow(() -> new ResourceNotFoundException("Город не найден"));

        WorkerOffer offer = offerRepository.findByUser(user).orElseGet(WorkerOffer::new);
        requireNotBlocked(offer);
        boolean wantActive = req.getIsActive() == null || req.getIsActive();
        if (wantActive) job.search.kg.service.moderation.OwnerGuard.requireNotBanned(user);
        offer.setUser(user);
        offer.setCity(city);
        if (req.getCategory() != null && !req.getCategory().isBlank()) {
            offer.setCategory(categories.require(job.search.kg.entity.ListingPhoto.Kind.SERVICE, req.getCategory(), offer.getCategory()));
        }
        offer.setSkills(String.join(WorkerOffer.SKILL_SEPARATOR, req.getSkills().stream()
                .map(String::trim).filter(s -> !s.isEmpty()).distinct().toList()));
        offer.setPrice(req.getPrice());
        offer.setPriceUnit(req.getPriceUnit() != null ? req.getPriceUnit() : WorkerOffer.PriceUnit.HOUR);
        offer.setDays(String.join(",", req.getDays()));
        offer.setDistrict(req.getDistrict());
        offer.setAbout(req.getAbout());
        offer.setPhone(userContactService.phoneFor(user, req.getPhone()));
        applyActive(offer, wantActive);
        return toResponse(offerRepository.save(offer), telegramId);
    }

    @Transactional(readOnly = true)
    public Optional<WorkerOfferResponse> mine(Long telegramId) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
        return offerRepository.findByUser(user).map(o -> toResponse(o, telegramId, true));
    }

    @Transactional(readOnly = true)
    public WorkerOfferResponse get(Long id, Long viewerTelegramId) {
        return offerRepository.findByIdWithUser(id).map(o -> toResponse(o, viewerTelegramId, true))
                .orElseThrow(() -> new ResourceNotFoundException("Карточка не найдена"));
    }

    @Transactional(readOnly = true)
    public List<WorkerOfferResponse> list(Long viewerTelegramId, Integer cityId) {
        return offerRepository.findActive(cityId).stream().map(o -> toResponse(o, viewerTelegramId)).toList();
    }

    @Transactional
    public WorkerOfferResponse setActive(Long telegramId, boolean active) {
        User user = userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
        WorkerOffer offer = offerRepository.findByUser(user)
                .orElseThrow(() -> new ResourceNotFoundException("Карточка не найдена"));
        requireNotBlocked(offer);
        if (active) job.search.kg.service.moderation.OwnerGuard.requireNotBanned(user);
        applyActive(offer, active);
        return toResponse(offerRepository.save(offer), telegramId);
    }

    /** После «на исправление» / отклонения модератором включение — это повторная проверка */
    private void applyActive(WorkerOffer offer, boolean active) {
        WorkerOffer.Status st = offer.getStatus();
        boolean moderated = st == WorkerOffer.Status.REJECTED || st == WorkerOffer.Status.PENDING_REVIEW
                || (st == WorkerOffer.Status.ARCHIVED && offer.getStatusComment() != null);
        if (active && moderated) {
            offer.setStatus(WorkerOffer.Status.PENDING_REVIEW);
            offer.setIsActive(false);
            String title = offer.getTitle() != null ? offer.getTitle() : "Мои услуги";
            ownerGuard.resubmitted(offer.getUser(), "Карточка услуг «" + title + "» отправлена");
            return;
        }
        offer.setIsActive(active);
        offer.setStatus(active ? WorkerOffer.Status.PUBLISHED : WorkerOffer.Status.PAUSED);
    }

    private static void requireNotBlocked(WorkerOffer offer) {
        if (offer.getStatus() == WorkerOffer.Status.BLOCKED) {
            throw new IllegalArgumentException("Карточка услуг заблокирована модератором. Напишите в поддержку");
        }
    }

    /** Нажали «Позвонить / WhatsApp / Telegram» — заявка на услугу */
    @Transactional
    public void contacted(Long id, Long viewerTelegramId, job.search.kg.entity.ListingContact.Channel channel) {
        media.recordContact(job.search.kg.entity.ListingPhoto.Kind.SERVICE, id, viewerTelegramId, channel);
    }

    public static List<String> splitSkills(String skills) {
        if (skills == null || skills.isBlank()) return List.of();
        return Arrays.stream(skills.split(Pattern.quote(WorkerOffer.SKILL_SEPARATOR)))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** Телеграм без username: бот передаёт исполнителю, что с ним хотят связаться */
    @Transactional
    public boolean contactAuthor(Long id, Long viewerTelegramId) {
        WorkerOffer o = offerRepository.findByIdWithUser(id)
                .orElseThrow(() -> new ResourceNotFoundException("Карточка не найдена"));
        boolean sent = contactRelayService.relay(viewerTelegramId, o.getUser(), "svc_" + id,
                "по вашим услугам в Work KG",
                "Здравствуйте! Вы хотели связаться по моим услугам в Work KG");
        if (sent) media.recordContact(job.search.kg.entity.ListingPhoto.Kind.SERVICE, id, viewerTelegramId, job.search.kg.entity.ListingContact.Channel.BOT);
        return sent;
    }

    private WorkerOfferResponse toResponse(WorkerOffer o, Long viewerTelegramId) {
        return toResponse(o, viewerTelegramId, false);
    }

    /** full — карточка целиком (фото, рейтинг); в списке не нужны */
    private WorkerOfferResponse toResponse(WorkerOffer o, Long viewerTelegramId, boolean full) {
        WorkerOfferResponse r = new WorkerOfferResponse();
        r.setId(o.getId());
        r.setSkills(splitSkills(o.getSkills()));
        r.setPrice(o.getPrice());
        r.setPriceUnit(o.getPriceUnit());
        r.setDays(o.getDays() == null || o.getDays().isBlank() ? List.of() : List.of(o.getDays().split(",")));
        r.setDistrict(o.getDistrict());
        r.setAbout(o.getAbout());
        r.setCityId(o.getCity().getId());
        r.setCityName(o.getCity().getNameRu());
        User u = o.getUser();
        r.setName(o.getDisplayName() != null && !o.getDisplayName().isBlank()
                ? o.getDisplayName() : ContactMasking.shortName(u.getFirstName(), u.getLastName()));
        boolean open = contactMasking.canSeeContacts(viewerTelegramId, u.getTelegramId());
        r.setPhone(open ? o.getPhone() : ContactMasking.mask(o.getPhone()));
        r.setTelegramUsername(open ? u.getUsername() : null);
        r.setContactsOpen(open);
        r.setHasPhone(o.getPhone() != null && !o.getPhone().isBlank());
        r.setHasTelegram(u.getUsername() != null && !u.getUsername().isBlank());
        r.setIsActive(o.getIsActive());
        r.setMine(u.getTelegramId().equals(viewerTelegramId));
        r.setCreatedAt(o.getCreatedAt());
        r.setTitle(o.getTitle());
        r.setCategory(o.getCategory());
        r.setCategoryTitle(categories.title(job.search.kg.entity.ListingPhoto.Kind.SERVICE, o.getCategory()));
        r.setExperience(o.getExperience());
        r.setScheduleNote(o.getScheduleNote());
        r.setPriceNegotiable(o.getPrice() == null);
        r.setStatus(o.getStatus() == null ? null : o.getStatus().name());
        if (full) {
            r.setPhotos(media.photoUrls(job.search.kg.entity.ListingPhoto.Kind.SERVICE, o.getId()));
            for (Object[] s : dealRepository.workerStats(List.of(u.getId()))) {
                if (s[1] != null) r.setRating(Math.round(((Number) s[1]).doubleValue() * 10) / 10.0);
                r.setReviewsCount(((Number) s[2]).intValue());
            }
        }
        return r;
    }
}
