package job.search.kg.service.user;

import job.search.kg.dto.request.user.SearchRequest;
import job.search.kg.dto.response.MediaResponse;
import job.search.kg.dto.response.VacancyResponse;
import job.search.kg.dto.response.user.ResumeResponse;
import job.search.kg.dto.response.user.ResumeStatisticsResponse;
import job.search.kg.dto.response.user.SearchResultResponse;
import job.search.kg.dto.response.user.VacancyStatisticsResponse;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.LocationService;
import job.search.kg.service.MinioStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BotSearchService {

    private final ResumeRepository resumeRepository;
    private final VacancyRepository vacancyRepository;
    private final BotAccessService accessService;
    private final VacancyBoostRepository vacancyBoostRepository;
    private final ResumeBoostRepository resumeBoostRepository;
    private final VacancyStatisticsRepository vacancyStatisticsRepository;
    private final ResumeStatisticsRepository resumeStatisticsRepository;
    private final ResumeMediaRepository resumeMediaRepository;
    private final VacancyMediaRepository vacancyMediaRepository;
    private final FreeAccessTrackingService freeAccessTrackingService;
    private final FreeAccessTrackingRepository freeAccessTrackingRepository;
    private final LocationService locationService;
    private final MinioStorageService minioStorageService;
    private final CompanyLogos companyLogos;

    private static final int FREE_DAILY_LIMIT = 3;
    private static final int MAX_PAGE_SIZE = 50;

    @Transactional
    public SearchResultResponse<VacancyResponse> searchVacancies(
            Long telegramId,
            SearchRequest request,
            Double userLatitude,
            Double userLongitude) {

        log.info("Starting vacancy search for user: {}, cityId: {}, sphereId: {}, categoryId: {}, subcategoryId: {}",
                telegramId, request.getCityId(), request.getSphereId(),
                request.getCategoryId(), request.getSubcategoryId());

        Specification<Vacancy> spec = buildVacancySpecification(
                request.getCityId(),
                request.getSphereId(),
                request.getCategoryId(),
                request.getSubcategoryId()
        );

        LocalDateTime now = LocalDateTime.now();
        Set<Long> boostedVacancyIds = vacancyBoostRepository.findActiveBoostVacancyIds(now);
        log.info("Found {} active boosted vacancies", boostedVacancyIds.size());

        List<Vacancy> vacancies = vacancyRepository.findAll(spec).stream()
                .filter(v -> SearchText.matches(request.getQuery(), v.getTitle(), v.getCompanyName(),
                        v.getSubcategory().getNameRu(), v.getCategory().getNameRu()))
                .toList();
        log.info("Found {} total vacancies matching specification", vacancies.size());

        vacancies = sortVacanciesByBoostAndDistance(vacancies, boostedVacancyIds, userLatitude, userLongitude);

        boolean hasSubscription = accessService.canSearchJobs(telegramId);
        List<Found<Vacancy>> found = arrange(vacancies, hasSubscription, boostedVacancyIds, Vacancy::getId,
                v -> v.getUser().getTelegramId().equals(telegramId), Vacancy::getCreatedAt,
                others -> getFreeAccessVacancyIdsOptimized(telegramId, request.getCityId(), request.getSphereId(),
                        request.getCategoryId(), request.getSubcategoryId(), others));

        List<Found<Vacancy>> page = page(found, request);
        Map<Long, List<VacancyMedia>> media = page.isEmpty() ? Map.of() : vacancyMediaRepository
                .findByVacancyIdInOrderByDisplayOrderAsc(page.stream().map(f -> f.item().getId()).toList())
                .stream().collect(Collectors.groupingBy(m -> m.getVacancy().getId()));

        SearchResultResponse<VacancyResponse> result = new SearchResultResponse<>();
        result.setResults(page.stream().map(f -> {
            List<VacancyMedia> files = media.getOrDefault(f.item().getId(), List.of());
            return f.open()
                    ? mapVacancyToResponse(f.item(), userLatitude, userLongitude, f.free(), f.boosted(), files)
                    : mapVacancyToResponseWithoutSubs(f.item(), userLatitude, userLongitude, f.free(), f.boosted(), files);
        }).toList());
        result.setTotal(found.size());
        log.info("Vacancy search completed for user: {}. Returning {} of {}", telegramId, page.size(), found.size());

        return result;
    }

    /** Место в выдаче: открыты ли контакты, бесплатный ли доступ, поднято ли объявление */
    record Found<T>(T item, boolean open, boolean free, boolean boosted) {}

    /**
     * Порядок выдачи. С подпиской — как отсортировано. Без неё: поднятые бесплатные, поднятые закрытые,
     * бесплатные, свои (новые сверху), остальные закрытые.
     */
    static <T> List<Found<T>> arrange(List<T> sorted, boolean hasSubscription, Set<Long> boosted, Function<T, Long> id,
                                      java.util.function.Predicate<T> own, Function<T, LocalDateTime> createdAt,
                                      Function<List<T>, Set<Long>> freeIds) {
        List<Found<T>> out = new ArrayList<>(sorted.size());
        if (hasSubscription) {
            for (T t : sorted) out.add(new Found<>(t, true, false, boosted.contains(id.apply(t))));
            return out;
        }
        List<T> mine = sorted.stream().filter(own).sorted(Comparator.comparing(createdAt).reversed()).toList();
        List<T> others = sorted.stream().filter(own.negate()).toList();
        Set<Long> free = freeIds.apply(others);
        for (boolean up : new boolean[]{true, false}) {
            for (boolean open : new boolean[]{true, false}) {
                if (!up && !open) {
                    for (T t : mine) out.add(new Found<>(t, true, false, boosted.contains(id.apply(t))));
                }
                for (T t : others) {
                    if (boosted.contains(id.apply(t)) == up && free.contains(id.apply(t)) == open) {
                        out.add(new Found<>(t, open, open, up));
                    }
                }
            }
        }
        return out;
    }

    /** Без size отдаём всё: так запрашивают старые версии приложения */
    static <T> List<T> page(List<T> all, SearchRequest request) {
        if (request.getSize() == null) return all;
        int size = Math.min(Math.max(request.getSize(), 1), MAX_PAGE_SIZE);
        long from = (long) Math.max(request.getPage() == null ? 0 : request.getPage(), 0) * size;
        if (from >= all.size()) return List.of();
        return all.subList((int) from, (int) Math.min(from + size, all.size()));
    }

    @Transactional
    public SearchResultResponse<ResumeResponse> searchResumes(Long telegramId, SearchRequest request) {
        log.info("[searchResumes] Start. telegramId={}, cityId={}, sphereId={}, categoryId={}, subcategoryId={}",
                telegramId, request.getCityId(), request.getSphereId(), request.getCategoryId(), request.getSubcategoryId());

        Specification<Resume> spec = buildResumeSpecification(
                request.getCityId(),
                request.getSphereId(),
                request.getCategoryId(),
                request.getSubcategoryId()
        );

        LocalDateTime now = LocalDateTime.now();
        Set<Long> boostedResumeIds = resumeBoostRepository.findActiveBoostResumeIds(now);

        List<Resume> resumes = resumeRepository.findAll(spec).stream()
                .filter(r -> SearchText.matches(request.getQuery(), r.getName(),
                        r.getSubcategory().getNameRu(), r.getCategory().getNameRu(), r.getDescription()))
                .toList();

        resumes = sortResumesByBoostOptimized(resumes, boostedResumeIds);

        boolean hasSubscription = accessService.canSearchEmployees(telegramId);
        List<Found<Resume>> found = arrange(resumes, hasSubscription, boostedResumeIds, Resume::getId,
                r -> r.getUser().getTelegramId().equals(telegramId), Resume::getCreatedAt,
                others -> getFreeAccessResumeIdsOptimized(telegramId, request.getCityId(), request.getSphereId(),
                        request.getCategoryId(), request.getSubcategoryId(), others));

        List<Found<Resume>> page = page(found, request);
        Map<Long, List<ResumeMedia>> media = page.isEmpty() ? Map.of() : resumeMediaRepository
                .findByResumeIdInOrderByDisplayOrderAsc(page.stream().map(f -> f.item().getId()).toList())
                .stream().collect(Collectors.groupingBy(m -> m.getResume().getId()));

        SearchResultResponse<ResumeResponse> result = new SearchResultResponse<>();
        result.setResults(page.stream().map(f -> {
            List<ResumeMedia> files = media.getOrDefault(f.item().getId(), List.of());
            return f.open()
                    ? mapResumeToResponse(f.item(), f.free(), f.boosted(), files)
                    : mapResumeToResponseWithoutSubs(f.item(), f.free(), f.boosted(), files);
        }).toList());
        result.setTotal(found.size());
        log.info("[searchResumes] Done. telegramId={}, returning {} of {}", telegramId, page.size(), found.size());

        return result;
    }

    /**
     * Сортировка вакансий с учетом boost и расстояния
     */
    private List<Vacancy> sortVacanciesByBoostAndDistance(
            List<Vacancy> vacancies,
            Set<Long> boostedIds,
            Double userLat,
            Double userLon) {

        return vacancies.stream()
                .sorted((v1, v2) -> {
                    boolean v1HasBoost = boostedIds.contains(v1.getId());
                    boolean v2HasBoost = boostedIds.contains(v2.getId());

                    // Сначала сортируем по boost
                    if (v1HasBoost && !v2HasBoost) return -1;
                    if (!v1HasBoost && v2HasBoost) return 1;

                    // Если оба с boost или оба без boost, сортируем по расстоянию
                    if (userLat != null && userLon != null) {
                        Double dist1 = calculateDistanceForVacancy(v1, userLat, userLon);
                        Double dist2 = calculateDistanceForVacancy(v2, userLat, userLon);

                        // Если оба имеют координаты - сортируем по расстоянию
                        if (dist1 != null && dist2 != null) {
                            int byDistance = Double.compare(dist1, dist2);
                            return byDistance != 0 ? byDistance : Long.compare(v2.getId(), v1.getId());
                        }

                        // Вакансии с координатами выше
                        if (dist1 != null) return -1;
                        if (dist2 != null) return 1;
                    }

                    // По умолчанию - по дате создания
                    int byDate = v2.getCreatedAt().compareTo(v1.getCreatedAt());
                    // одинаковая дата — по id, иначе страницы могли бы пересечься
                    return byDate != 0 ? byDate : Long.compare(v2.getId(), v1.getId());
                })
                .collect(Collectors.toList());
    }

    /**
     * Вспомогательный метод для расчета расстояния до вакансии
     */
    private Double calculateDistanceForVacancy(Vacancy vacancy, Double userLat, Double userLon) {
        if (vacancy.getLatitude() != null && vacancy.getLongitude() != null) {
            return locationService.calculateDistance(
                    userLat, userLon,
                    vacancy.getLatitude(), vacancy.getLongitude()
            );
        }
        return null;
    }

    /**
     * Маппинг вакансии с расстоянием
     */
    public VacancyResponse mapVacancyToResponse(Vacancy vacancy, Double userLat, Double userLon, boolean isfree, boolean isBoosted) {
        return mapVacancyToResponse(vacancy, userLat, userLon, isfree, isBoosted,
                vacancyMediaRepository.findByVacancyIdOrderByDisplayOrderAsc(vacancy.getId()));
    }

    private VacancyResponse mapVacancyToResponse(Vacancy vacancy, Double userLat, Double userLon, boolean isfree, boolean isBoosted, List<VacancyMedia> media) {
        VacancyResponse response = new VacancyResponse();
        response.setPhone(vacancy.getPhone());

        // Добавляем расстояние
        if (userLat != null && userLon != null &&
                vacancy.getLatitude() != null && vacancy.getLongitude() != null) {

            double distance = locationService.calculateDistance(
                    userLat, userLon,
                    vacancy.getLatitude(), vacancy.getLongitude()
            );
            response.setDistanceKm(distance);
        }

        return getVacancyResponse(vacancy, response, isfree, isBoosted, media);
    }

    public VacancyResponse mapVacancyToResponseWithoutSubs(Vacancy vacancy, Double userLat, Double userLon, boolean isFree, boolean isBoosted) {
        return mapVacancyToResponseWithoutSubs(vacancy, userLat, userLon, isFree, isBoosted,
                vacancyMediaRepository.findByVacancyIdOrderByDisplayOrderAsc(vacancy.getId()));
    }

    private VacancyResponse mapVacancyToResponseWithoutSubs(Vacancy vacancy, Double userLat, Double userLon, boolean isFree, boolean isBoosted, List<VacancyMedia> media) {
        VacancyResponse response = new VacancyResponse();

        if (vacancy.getPhone() != null && !vacancy.getPhone().isEmpty()) {
            String phone = vacancy.getPhone();
            String maskedPhone = phone.length() > 6 ? phone.substring(0, 6) + " *** ***" : "*** *** ***";
            response.setPhone(maskedPhone);
        }

        // Добавляем расстояние
        if (userLat != null && userLon != null &&
                vacancy.getLatitude() != null && vacancy.getLongitude() != null) {

            double distance = locationService.calculateDistance(
                    userLat, userLon,
                    vacancy.getLatitude(), vacancy.getLongitude()
            );
            response.setDistanceKm(distance);
        }

        return getVacancyResponse(vacancy, response, isFree, isBoosted, media);
    }

    // Старые методы без location параметров для обратной совместимости
    public VacancyResponse mapVacancyToResponse(Vacancy vacancy) {
        return mapVacancyToResponse(vacancy, null, null, false, false);
    }

    public VacancyResponse mapVacancyToResponseWithoutSubs(Vacancy vacancy) {
        return mapVacancyToResponseWithoutSubs(vacancy, null, null, false, false);
    }


    protected Set<Long> getFreeAccessVacancyIdsOptimized(
            Long telegramId,
            Integer cityId,
            Integer sphereId,
            Integer categoryId,
            Integer subcategoryId,
            List<Vacancy> sortedVacancies) {

        // Если вакансий нет вообще — сразу возвращаем пустой set
        if (sortedVacancies.isEmpty()) {
            return Collections.emptySet();
        }

        LocalDate today = LocalDate.now();
        String searchKey = buildSearchKey("VACANCY", cityId, sphereId, categoryId, subcategoryId);

        List<Long> cachedIds = freeAccessTrackingRepository
                .findTodayFreeAccessIds(telegramId, searchKey, today);

        // Максимально возможное количество бесплатных вакансий
        // (либо 3, либо меньше если вакансий мало)
        int effectiveLimit = Math.min(FREE_DAILY_LIMIT, sortedVacancies.size());

        // Кэш валиден если содержит нужное количество записей
        if (cachedIds.size() >= effectiveLimit) {
            return new HashSet<>(cachedIds.subList(0, effectiveLimit));
        }

        // Берём первые effectiveLimit вакансий из отсортированного списка
        List<Long> selectedIds = sortedVacancies.stream()
                .limit(effectiveLimit)
                .map(Vacancy::getId)
                .collect(Collectors.toList());

        // Сохраняем только если кэш неполный или пустой
        freeAccessTrackingService.saveBatch(telegramId, searchKey, selectedIds, today);

        return new HashSet<>(selectedIds);
    }

    private Set<Long> getFreeAccessResumeIdsOptimized(
            Long telegramId,
            Integer cityId,
            Integer sphereId,
            Integer categoryId,
            Integer subcategoryId,
            List<Resume> sortedResumes) {

        // Если резюме нет вообще — сразу возвращаем пустой set
        if (sortedResumes.isEmpty()) {
            return Collections.emptySet();
        }

        LocalDate today = LocalDate.now();
        String searchKey = buildSearchKey("RESUME", cityId, sphereId, categoryId, subcategoryId);

        List<Long> cachedIds = freeAccessTrackingRepository
                .findTodayFreeAccessIds(telegramId, searchKey, today);

        // Максимально возможное количество бесплатных резюме
        int effectiveLimit = Math.min(FREE_DAILY_LIMIT, sortedResumes.size());

        // Кэш валиден если содержит нужное количество записей
        if (cachedIds.size() >= effectiveLimit) {
            return new HashSet<>(cachedIds.subList(0, effectiveLimit));
        }

        // Берём первые effectiveLimit резюме из отсортированного списка
        List<Long> selectedIds = sortedResumes.stream()
                .limit(effectiveLimit)
                .map(Resume::getId)
                .collect(Collectors.toList());

        // Сохраняем только если кэш неполный или пустой
        freeAccessTrackingService.saveBatch(telegramId, searchKey, selectedIds, today);

        return new HashSet<>(selectedIds);
    }

    private List<Resume> sortResumesByBoostOptimized(List<Resume> resumes, Set<Long> boostedIds) {
        return resumes.stream()
                .sorted((r1, r2) -> {
                    boolean r1HasBoost = boostedIds.contains(r1.getId());
                    boolean r2HasBoost = boostedIds.contains(r2.getId());

                    if (r1HasBoost && !r2HasBoost) return -1;
                    if (!r1HasBoost && r2HasBoost) return 1;

                    int byDate = r2.getCreatedAt().compareTo(r1.getCreatedAt());
                    return byDate != 0 ? byDate : Long.compare(r2.getId(), r1.getId());
                })
                .collect(Collectors.toList());
    }

    private String buildSearchKey(String type, Integer cityId, Integer sphereId,
                                  Integer categoryId, Integer subcategoryId) {
        return String.format("%s_C%d_S%d_CAT%d_SUB%d",
                type,
                cityId != null ? cityId : 0,
                sphereId != null ? sphereId : 0,
                categoryId != null ? categoryId : 0,
                subcategoryId != null ? subcategoryId : 0
        );
    }

    private Specification<Resume> buildResumeSpecification(
            Integer cityId, Integer sphereId, Integer categoryId, Integer subcategoryId) {

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            // карточке нужны автор, город, профессия и просмотры — берём одним запросом, а не по одному на объявление
            root.fetch("user");
            root.fetch("city");
            root.fetch("subcategory");
            root.fetch("category").fetch("sphere", JoinType.LEFT);
            root.fetch("statistics", JoinType.LEFT);
            predicates.add(cb.equal(root.get("isActive"), true));

            if (cityId != null) {
                predicates.add(cb.equal(root.get("city").get("id"), cityId));
            }
            if (sphereId != null) {
                Join<Resume, Category> categoryJoin = root.join("category");
                predicates.add(cb.equal(categoryJoin.get("sphere").get("id"), sphereId));
            }
            if (categoryId != null) {
                predicates.add(cb.equal(root.get("category").get("id"), categoryId));
            }
            if (subcategoryId != null) {
                predicates.add(cb.equal(root.get("subcategory").get("id"), subcategoryId));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private Specification<Vacancy> buildVacancySpecification(
            Integer cityId, Integer sphereId, Integer categoryId, Integer subcategoryId) {

        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            // карточке нужны автор, город, профессия и просмотры — берём одним запросом, а не по одному на объявление
            root.fetch("user");
            root.fetch("city");
            root.fetch("subcategory");
            root.fetch("category").fetch("sphere", JoinType.LEFT);
            root.fetch("statistics", JoinType.LEFT);
            predicates.add(cb.equal(root.get("isActive"), true));

            if (cityId != null) {
                predicates.add(cb.equal(root.get("city").get("id"), cityId));
            }
            if (sphereId != null) {
                Join<Vacancy, Category> categoryJoin = root.join("category");
                predicates.add(cb.equal(categoryJoin.get("sphere").get("id"), sphereId));
            }
            if (categoryId != null) {
                predicates.add(cb.equal(root.get("category").get("id"), categoryId));
            }
            if (subcategoryId != null) {
                predicates.add(cb.equal(root.get("subcategory").get("id"), subcategoryId));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    @Transactional
    public void trackVacancyView(Long vacancyId) {
        Vacancy vacancy = vacancyRepository.findById(vacancyId)
                .orElseThrow(() -> new ResourceNotFoundException("Вакансия не найдена"));

        VacancyStatistics stats = vacancyStatisticsRepository
                .findByVacancyId(vacancyId)
                .orElseGet(() -> {
                    VacancyStatistics newStats = VacancyStatistics.builder()
                            .vacancy(vacancy)
                            .viewsCount(0L)
                            .contactClicksCount(0L)
                            .responseCount(0L)
                            .build();
                    return vacancyStatisticsRepository.save(newStats);
                });

        stats.incrementViews();
        vacancyStatisticsRepository.save(stats);
    }

    @Transactional
    public void trackVacancyContactClick(Long vacancyId) {
        VacancyStatistics stats = vacancyStatisticsRepository
                .findByVacancyId(vacancyId)
                .orElseThrow(() -> new ResourceNotFoundException("Vacancy statistics not found"));

        stats.incrementContactClicks();
        vacancyStatisticsRepository.save(stats);
    }

    @Transactional
    public void trackResumeView(Long resumeId) {
        Resume resume = resumeRepository.findById(resumeId)
                .orElseThrow(() -> new ResourceNotFoundException("Резюме не найдено"));

        ResumeStatistics stats = resumeStatisticsRepository
                .findByResumeId(resumeId)
                .orElseGet(() -> {
                    ResumeStatistics newStats = ResumeStatistics.builder()
                            .resume(resume)
                            .viewsCount(0L)
                            .contactClicksCount(0L)
                            .invitationCount(0L)
                            .build();
                    return resumeStatisticsRepository.save(newStats);
                });

        stats.incrementViews();
        resumeStatisticsRepository.save(stats);
    }

    @Transactional
    public void trackResumeContactClick(Long resumeId) {
        ResumeStatistics stats = resumeStatisticsRepository
                .findByResumeId(resumeId)
                .orElseThrow(() -> new ResourceNotFoundException("Статистика резюме не найдена"));

        stats.incrementContactClicks();
        resumeStatisticsRepository.save(stats);
    }

    public ResumeResponse mapResumeToResponse(Resume resume, boolean isFree, boolean isBoosted) {
        return mapResumeToResponse(resume, isFree, isBoosted,
                resumeMediaRepository.findByResumeIdOrderByDisplayOrderAsc(resume.getId()));
    }

    private ResumeResponse mapResumeToResponse(Resume resume, boolean isFree, boolean isBoosted, List<ResumeMedia> media) {
        ResumeResponse response = new ResumeResponse();
        response.setId(resume.getId());
        response.setName(resume.getName());
        response.setAge(resume.getAge());
        response.setGender(resume.getGender());
        response.setCityName(resume.getCity().getNameRu());
        response.setCategoryName(resume.getCategory().getNameRu());
        response.setSubcategoryName(resume.getSubcategory().getNameRu());
        response.setExperience(resume.getExperience());
        response.setDescription(resume.getDescription());
        response.setTelegramUsername(resume.getUser().getUsername());
        response.setPhone(resume.getPhone());
        response.setCityId(resume.getCity().getId());
        response.setSphereId(resume.getCategory().getSphere().getId());
        response.setCategoryId(resume.getCategory().getId());
        response.setSubcategoryId(resume.getSubcategory().getId());
        response.setFree(isFree);
        response.setBoosted(isBoosted);
        response.setTelegramUsername(resume.getUser().getUsername());
        ResumeStatistics stats = resume.getStatistics();
        response.setViewsCount(stats == null ? 0L : stats.getViewsCount());
        response.setContactClicksCount(stats == null ? 0L : stats.getContactClicksCount());

        List<MediaResponse> mediaList = media
                .stream()
                .map(this::mapResumeMediaToResponse)
                .collect(Collectors.toList());
        response.setMedia(mediaList);

        return response;
    }

    public ResumeResponse mapResumeToResponseWithoutSubs(Resume resume, boolean isFree, boolean isBoosted) {
        return mapResumeToResponseWithoutSubs(resume, isFree, isBoosted,
                resumeMediaRepository.findByResumeIdOrderByDisplayOrderAsc(resume.getId()));
    }

    private ResumeResponse mapResumeToResponseWithoutSubs(Resume resume, boolean isFree, boolean isBoosted, List<ResumeMedia> media) {
        ResumeResponse response = new ResumeResponse();

        if (resume.getPhone() != null && !resume.getPhone().isEmpty()) {
            String phone = resume.getPhone();
            String maskedPhone = phone.length() > 6 ? phone.substring(0, 6) + " *** ***" : "*** *** ***";
            response.setPhone(maskedPhone);
        }

        response.setId(resume.getId());
        response.setName(resume.getName());
        response.setAge(resume.getAge());
        response.setGender(resume.getGender());
        response.setCityName(resume.getCity().getNameRu());
        response.setCategoryName(resume.getCategory().getNameRu());
        response.setSubcategoryName(resume.getSubcategory().getNameRu());
        response.setExperience(resume.getExperience());
        response.setDescription(resume.getDescription());
        response.setFree(isFree);
        response.setBoosted(isBoosted);
        response.setCityId(resume.getCity().getId());
        response.setSphereId(resume.getCategory().getSphere().getId());
        response.setCategoryId(resume.getCategory().getId());
        response.setSubcategoryId(resume.getSubcategory().getId());
        response.setTelegramUsername(resume.getUser().getUsername());
        ResumeStatistics stats = resume.getStatistics();
        response.setViewsCount(stats == null ? 0L : stats.getViewsCount());
        response.setContactClicksCount(stats == null ? 0L : stats.getContactClicksCount());

        List<MediaResponse> mediaList = media
                .stream()
                .map(this::mapResumeMediaToResponse)
                .collect(Collectors.toList());
        response.setMedia(mediaList);

        return response;
    }

    // Старые методы без параметров для обратной совместимости
    public ResumeResponse mapResumeToResponse(Resume resume) {
        return mapResumeToResponse(resume, false, false);
    }

    public ResumeResponse mapResumeToResponseWithoutSubs(Resume resume) {
        return mapResumeToResponseWithoutSubs(resume, false, false);
    }

    @Transactional(readOnly = true)
    public VacancyStatisticsResponse getVacancyStatistics(Long vacancyId) {
        Vacancy vacancy = vacancyRepository.findById(vacancyId)
                .orElseThrow(() -> new ResourceNotFoundException("Вакансия не найдена"));

        VacancyStatistics stats = vacancyStatisticsRepository
                .findByVacancyId(vacancyId)
                .orElseGet(() -> VacancyStatistics.builder()
                        .vacancy(vacancy)
                        .viewsCount(0L)
                        .contactClicksCount(0L)
                        .responseCount(0L)
                        .build());

        return VacancyStatisticsResponse.builder()
                .vacancyId(vacancy.getId())
                .vacancyTitle(vacancy.getTitle())
                .viewsCount(stats.getViewsCount())
                .contactClicksCount(stats.getContactClicksCount())
                .responseCount(stats.getResponseCount())
                .build();
    }

    @Transactional(readOnly = true)
    public ResumeStatisticsResponse getResumeStatistics(Long resumeId) {
        Resume resume = resumeRepository.findById(resumeId)
                .orElseThrow(() -> new ResourceNotFoundException("Резюме не найдено"));

        ResumeStatistics stats = resumeStatisticsRepository
                .findByResumeId(resumeId)
                .orElseGet(() -> ResumeStatistics.builder()
                        .resume(resume)
                        .viewsCount(0L)
                        .contactClicksCount(0L)
                        .invitationCount(0L)
                        .build());

        return ResumeStatisticsResponse.builder()
                .resumeId(resume.getId())
                .resumeName(resume.getName())
                .viewsCount(stats.getViewsCount())
                .contactClicksCount(stats.getContactClicksCount())
                .invitationCount(stats.getInvitationCount())
                .build();
    }

    @NonNull
    private VacancyResponse getVacancyResponse(Vacancy vacancy, VacancyResponse response, boolean isFree, boolean isBoosted, List<VacancyMedia> media) {
        response.setId(vacancy.getId());
        response.setTitle(vacancy.getTitle());
        response.setDescription(vacancy.getDescription());
        response.setSalary(vacancy.getSalary());
        response.setCompanyName(vacancy.getCompanyName());
        response.setCompanyLogoUrl(vacancy.getCompanyLogoUrl() != null
                ? companyLogos.resolve(vacancy.getCompanyLogoUrl()) : companyLogos.forOwner(vacancy.getUser().getId()));
        response.setCityName(vacancy.getCity().getNameRu());
        response.setCategoryName(vacancy.getCategory().getNameRu());
        response.setSubcategoryName(vacancy.getSubcategory().getNameRu());
        response.setCreatedAt(vacancy.getCreatedAt());
        response.setLatitude(vacancy.getLatitude());
        response.setLongitude(vacancy.getLongitude());

        if (response.getPhone() != null && !response.getPhone().contains("***")) {
            response.setTelegramUsername(vacancy.getUser().getUsername());
        }

        response.setExperienceInYear(vacancy.getExperienceInYear());
        response.setAddress(vacancy.getAddress());
        response.setMaxAge(vacancy.getMaxAge());
        response.setMinAge(vacancy.getMinAge());
        response.setPreferredGender(vacancy.getPreferredGender());
        response.setSchedule(vacancy.getSchedule());
        response.setCityId(vacancy.getCity().getId());
        response.setSphereId(vacancy.getCategory().getSphere().getId());
        response.setCategoryId(vacancy.getCategory().getId());
        response.setSubcategoryId(vacancy.getSubcategory().getId());
        // username — только когда контакты открыты (см. проверку телефона выше); раньше перезаписывался всегда
        response.setFree(isFree);
        response.setVoiceUrl(vacancy.getVoiceUrl() == null ? null : minioStorageService.resolveUrl(vacancy.getVoiceUrl()));
        response.setVoiceDuration(vacancy.getVoiceUrl() == null ? null : vacancy.getVoiceDuration());
        response.setBoosted(isBoosted);
        VacancyStatistics stats = vacancy.getStatistics();
        response.setViewsCount(stats == null ? 0L : stats.getViewsCount());
        response.setContactClicksCount(stats == null ? 0L : stats.getContactClicksCount());

        List<MediaResponse> mediaList = media
                .stream()
                .map(this::mapVacancyMediaToResponse)
                .collect(Collectors.toList());
        response.setMedia(mediaList);

        return response;
    }

    private MediaResponse mapResumeMediaToResponse(ResumeMedia media) {
        return MediaResponse.builder()
                .id(media.getId())
                .mediaType(media.getMediaType().name())
                .fileUrl(minioStorageService.resolveUrl(media.getFileUrl()))
                .fileName(media.getFileName())
                .fileSize(media.getFileSize())
                .displayOrder(media.getDisplayOrder())
                .uploadedAt(media.getUploadedAt())
                .build();
    }

    private MediaResponse mapVacancyMediaToResponse(VacancyMedia media) {
        return MediaResponse.builder()
                .id(media.getId())
                .mediaType(media.getMediaType().name())
                .fileUrl(minioStorageService.resolveUrl(media.getFileUrl()))
                .fileName(media.getFileName())
                .fileSize(media.getFileSize())
                .displayOrder(media.getDisplayOrder())
                .uploadedAt(media.getUploadedAt())
                .build();
    }
}