package job.search.kg.dto.ops;

import job.search.kg.entity.Company;
import job.search.kg.entity.Resume;

import java.time.LocalDateTime;
import java.util.List;

/** Соискатели и работодатели в админке (ТЗ, п. 3–4) */
public final class OpsDtos {
    private OpsDtos() {
    }

    /** Человек: зарегистрированный или предварительный (создан оператором) */
    public record Person(Long userId, Long telegramId, String name, String username, String phone,
                         boolean registered, LocalDateTime createdAt) {
    }

    /**
     * Чей профиль: userId существующего пользователя, или ФИО + телефон для предварительной записи.
     * consentMethod обязателен, когда оператор создаёт запись от имени человека.
     */
    public record Owner(Long userId, String fullName, String phone) {
    }

    public record ResumeRequest(Owner owner, String name, String phone, Integer cityId, Integer categoryId, Integer subcategoryId,
                                Integer experience, String education, Integer age, Resume.Gender gender,
                                String desiredSalary, String workSchedule, String description,
                                String consentMethod, Boolean consentConfirmed) {
    }

    public record ResumeRow(Long id, String name, String phone, String city, String category, String subcategory,
                            Integer experience, Integer age, Resume.ModerationStatus status, boolean visible,
                            Person owner, Long createdByAdminId, String createdByName,
                            LocalDateTime createdAt, LocalDateTime updatedAt) {
    }

    public record ResumeView(ResumeRow row, Integer cityId, Integer categoryId, Integer subcategoryId, String education,
                             Resume.Gender gender, String desiredSalary, String workSchedule, String description,
                             String photoUrl, String moderationComment, String consentMethod,
                             LocalDateTime consentConfirmedAt, List<HistoryItem> history) {
    }

    public record CompanyRequest(Owner owner, String name, String contactName, String contactPhone, Integer cityId,
                                 String address, String sphere, String about, String type,
                                 String consentMethod, Boolean consentConfirmed) {
    }

    public record CompanyRow(Long id, String name, String contactName, String contactPhone, String city, String sphere,
                             Company.Status status, boolean verified, long activeVacancies, Person owner,
                             Long createdByAdminId, String createdByName, LocalDateTime createdAt) {
    }

    public record CompanyView(CompanyRow row, Integer cityId, String address, String about, String type,
                              String statusComment, String consentMethod, LocalDateTime consentConfirmedAt,
                              List<HistoryItem> history) {
    }

    /** Действие над записью: PUBLISH, SUBMIT, APPROVE, REJECT, PAUSE, ARCHIVE, DRAFT (анкета);
     *  VERIFY, UNVERIFY, BLOCK, UNBLOCK, ARCHIVE, RESTORE, APPROVE, REJECT (работодатель) */
    public record StatusAction(String action, String comment) {
    }

    public record HistoryItem(LocalDateTime at, String who, String action, String summary, String changes) {
    }

    // ---------- Вакансии (ТЗ, п. 5) ----------

    /** companyId — работодатель из раздела «Работодатели»; без него — owner + companyName */
    public record VacancyRequest(Long companyId, Owner owner, String companyName, String title, Integer cityId, String district,
                                 String address, Integer categoryId, Integer subcategoryId, Integer headcount,
                                 Integer salaryFrom, Integer salaryTo, String schedule, String requirements,
                                 Integer experience, String duties, String phone, String additionalInfo,
                                 String consentMethod, Boolean consentConfirmed) {
    }

    public record VacancyRow(Long id, String title, String companyName, Long companyId, String city, String subcategory,
                             String salary, job.search.kg.entity.Vacancy.ModerationStatus status, boolean visible,
                             long responses, Person owner, Long createdByAdminId, String createdByName,
                             LocalDateTime createdAt, LocalDateTime expiresAt) {
    }

    public record VacancyView(VacancyRow row, Integer cityId, String district, String address, Integer categoryId,
                              Integer subcategoryId, Integer headcount, Integer salaryFrom, Integer salaryTo, String schedule,
                              String requirements, Integer experience, String duties, String phone, String additionalInfo,
                              String moderationComment, String consentMethod, LocalDateTime publishedAt,
                              List<HistoryItem> history) {
    }

    public record ResponseRow(Long id, String applicantName, String applicantUsername, String resumeName, String phone,
                              String message, String status, LocalDateTime createdAt) {
    }

    public record ExtendRequest(Integer days) {
    }

    // ---------- Разовые задания (ТЗ, п. 6) ----------

    /** companyId — заказчик из «Работодателей»; без него — owner (найденный или новый по телефону) */
    public record GigRequest(Long companyId, Owner owner, String title, job.search.kg.entity.Gig.Category category,
                             String description, Integer cityId, String district, String address, java.time.LocalDate workDate,
                             String timeText, Integer peopleCount, Integer pay, job.search.kg.entity.Gig.PayUnit payUnit,
                             Boolean urgent, String phone, String requirements, String consentMethod, Boolean consentConfirmed) {
    }

    public record GigRow(Long id, String title, String category, String categoryTitle, String city, java.time.LocalDate workDate,
                         Integer pay, job.search.kg.entity.Gig.PayUnit payUnit, job.search.kg.entity.Gig.Status status,
                         boolean visible, long responses, Person owner, Long createdByAdminId, String createdByName,
                         LocalDateTime createdAt) {
    }

    public record GigView(GigRow row, Integer cityId, String district, String address, String description, String requirements,
                          String timeText, String peopleCount, boolean urgent, String phone, String statusComment,
                          String consentMethod, List<job.search.kg.service.listing.ListingMediaService.Photo> photos,
                          List<HistoryItem> history) {
    }

    // ---------- Услуги (ТЗ, п. 7) ----------

    public record ServiceRequest(Long companyId, Owner owner, String title, job.search.kg.entity.WorkerOffer.Category category,
                                 String description, String displayName, Integer cityId, String district, String phone,
                                 Integer price, job.search.kg.entity.WorkerOffer.PriceUnit priceUnit, String experience,
                                 List<String> days, String scheduleNote, List<String> skills,
                                 String consentMethod, Boolean consentConfirmed) {
    }

    public record ServiceRow(Long id, String title, String category, String categoryTitle, String displayName, String city,
                             String price, job.search.kg.entity.WorkerOffer.Status status, boolean visible, long requests,
                             Double rating, int reviews, Person owner, Long createdByAdminId, String createdByName,
                             LocalDateTime createdAt) {
    }

    public record ServiceView(ServiceRow row, Integer cityId, String district, String description, String phone, Integer price,
                              job.search.kg.entity.WorkerOffer.PriceUnit priceUnit, String experience, List<String> days,
                              String scheduleNote, List<String> skills, String statusComment, String consentMethod,
                              List<job.search.kg.service.listing.ListingMediaService.Photo> photos, List<ReviewRow> reviewList,
                              List<HistoryItem> history) {
    }

    /** Отзыв заказчика о специалисте по подтверждённой работе */
    public record ReviewRow(Long dealId, String author, String work, Short stars, Short punctual, Short quality,
                            Short communication, String text, String status, LocalDateTime at) {
    }

    public record CategoryRef(String code, String title) {
    }
}
