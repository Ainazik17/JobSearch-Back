package job.search.kg.service.moderation;

import job.search.kg.dto.ops.OpsDtos.Person;
import job.search.kg.entity.*;
import job.search.kg.entity.ModerationCase.Decision;
import job.search.kg.entity.ModerationCase.TargetType;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.ops.OperatorPeopleService;
import job.search.kg.service.user.BotWorkerOfferService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;

/**
 * Объекты модерации: вакансия, анкета, задание, услуга, компания, человек.
 * Здесь — как описать объект модератору и как применить к нему решение (статус + видимость в приложении и боте).
 */
@Service
@RequiredArgsConstructor
public class ModerationTargets {

    private static final ZoneId BISHKEK = ZoneId.of("Asia/Bishkek");

    private final VacancyRepository vacancyRepository;
    private final ResumeRepository resumeRepository;
    private final GigRepository gigRepository;
    private final WorkerOfferRepository offerRepository;
    private final CompanyRepository companyRepository;
    private final UserRepository userRepository;

    /** Что видит модератор: название, текст, статус, владелец */
    public record Info(TargetType type, Long id, boolean exists, String title, String text, String status, boolean visible,
                       Person owner, Long ownerUserId, String phone, LocalDateTime createdAt) {

        static Info missing(TargetType type, Long id) {
            return new Info(type, id, false, "Удалено", null, "DELETED", false, null, null, null, null);
        }
    }

    public Info info(TargetType type, Long id) {
        return switch (type) {
            case VACANCY -> vacancyRepository.findById(id).map(v -> new Info(type, id, true, v.getTitle(),
                    join(v.getCompanyName(), v.getSalary(), v.getDescription(), v.getAddress()), v.getModerationStatus().name(),
                    Boolean.TRUE.equals(v.getIsActive()), OperatorPeopleService.person(v.getUser()), v.getUser().getId(), v.getPhone(),
                    v.getCreatedAt())).orElseGet(() -> Info.missing(type, id));
            case RESUME -> resumeRepository.findById(id).map(r -> new Info(type, id, true, r.getName(),
                    join(r.getSubcategory() == null ? null : r.getSubcategory().getNameRu(), r.getDescription()),
                    r.getModerationStatus().name(), Boolean.TRUE.equals(r.getIsActive()), OperatorPeopleService.person(r.getUser()),
                    r.getUser().getId(), r.getPhone(), r.getCreatedAt())).orElseGet(() -> Info.missing(type, id));
            case GIG -> gigRepository.findById(id).map(g -> new Info(type, id, true, g.getTitle(),
                    join(g.getPay() == null ? "Договорная" : g.getPay() + " сом", g.getDescription(), g.getRequirements(), g.getAddress()), g.getStatus().name(),
                    Boolean.TRUE.equals(g.getIsActive()), OperatorPeopleService.person(g.getUser()), g.getUser().getId(), g.getPhone(),
                    g.getCreatedAt())).orElseGet(() -> Info.missing(type, id));
            case SERVICE -> offerRepository.findById(id).map(o -> new Info(type, id, true,
                    o.getTitle() != null ? o.getTitle() : String.join(", ", BotWorkerOfferService.splitSkills(o.getSkills())),
                    join(o.getDisplayName(), o.getAbout(), o.getExperience()), o.getStatus().name(), Boolean.TRUE.equals(o.getIsActive()),
                    OperatorPeopleService.person(o.getUser()), o.getUser().getId(), o.getPhone(), o.getCreatedAt()))
                    .orElseGet(() -> Info.missing(type, id));
            case COMPANY -> companyRepository.findById(id).map(c -> new Info(type, id, true, c.getName(),
                    join(c.getContactName(), c.getAddress(), c.getAbout()), c.getStatus().name(), c.getStatus() == Company.Status.ACTIVE,
                    OperatorPeopleService.person(c.getUser()), c.getUser().getId(), c.getContactPhone(), c.getCreatedAt()))
                    .orElseGet(() -> Info.missing(type, id));
            case USER -> userRepository.findById(id).map(u -> {
                Person p = OperatorPeopleService.person(u);
                String status = Boolean.TRUE.equals(u.getIsBanned()) ? "BANNED" : "ACTIVE";
                return new Info(type, id, true, p.name() == null ? "Без имени" : p.name(),
                        join(u.getUsername() == null ? null : "@" + u.getUsername(), u.getBanReason()), status,
                        !Boolean.TRUE.equals(u.getIsBanned()), p, u.getId(), u.getPhone(), u.getCreatedAt());
            }).orElseGet(() -> Info.missing(type, id));
        };
    }

    /** Владелец объекта (кому писать о решении) */
    public Optional<User> owner(TargetType type, Long id) {
        Info i = info(type, id);
        return i.ownerUserId() == null ? Optional.empty() : userRepository.findById(i.ownerUserId());
    }

    /**
     * Применить решение. APPROVE — публикует объект, если он ждал проверки / был на исправлении (иначе ничего не меняет);
     * FIX — скрывает до исправления; REJECT — в архив; BLOCK — блокировка (у человека — бан до until).
     * @return «было → стало» для журнала
     */
    public String apply(TargetType type, Long id, Decision d, String comment, LocalDateTime until) {
        if (d == Decision.DISMISS) return null;
        return switch (type) {
            case VACANCY -> {
                Vacancy v = vacancyRepository.findById(id).orElseThrow(() -> notFound());
                Vacancy.ModerationStatus prev = v.getModerationStatus();
                Vacancy.ModerationStatus next = switch (d) {
                    case APPROVE -> prev == Vacancy.ModerationStatus.PENDING_REVIEW || prev == Vacancy.ModerationStatus.REJECTED
                            ? Vacancy.ModerationStatus.PUBLISHED : prev;
                    case FIX -> Vacancy.ModerationStatus.REJECTED;
                    case REJECT -> Vacancy.ModerationStatus.ARCHIVED;
                    case BLOCK -> Vacancy.ModerationStatus.BLOCKED;
                    default -> prev;
                };
                if (next != prev) {
                    v.setModerationStatus(next);
                    v.setIsActive(next == Vacancy.ModerationStatus.PUBLISHED);
                    if (next == Vacancy.ModerationStatus.PUBLISHED && v.getPublishedAt() == null) v.setPublishedAt(LocalDateTime.now());
                    if (next == Vacancy.ModerationStatus.ARCHIVED) v.setClosedAt(LocalDateTime.now());
                } else if (d == Decision.APPROVE) {
                    yield null;
                }
                v.setModerationComment(d == Decision.APPROVE ? null : trim(comment));
                v.setUpdatedAt(LocalDateTime.now());
                vacancyRepository.save(v);
                yield prev + " → " + next;
            }
            case RESUME -> {
                Resume r = resumeRepository.findById(id).orElseThrow(() -> notFound());
                Resume.ModerationStatus prev = r.getModerationStatus();
                Resume.ModerationStatus next = switch (d) {
                    case APPROVE -> prev == Resume.ModerationStatus.PENDING_REVIEW || prev == Resume.ModerationStatus.REJECTED
                            ? Resume.ModerationStatus.PUBLISHED : prev;
                    case FIX -> Resume.ModerationStatus.REJECTED;
                    case REJECT -> Resume.ModerationStatus.ARCHIVED;
                    case BLOCK -> Resume.ModerationStatus.BLOCKED;
                    default -> prev;
                };
                if (next == prev && d == Decision.APPROVE) yield null;
                r.setModerationStatus(next);
                r.setIsActive(next == Resume.ModerationStatus.PUBLISHED);
                r.setModerationComment(d == Decision.APPROVE ? null : trim(comment));
                r.setUpdatedAt(LocalDateTime.now());
                resumeRepository.save(r);
                yield prev + " → " + next;
            }
            case GIG -> {
                Gig g = gigRepository.findById(id).orElseThrow(() -> notFound());
                Gig.Status prev = g.getStatus();
                Gig.Status next = switch (d) {
                    case APPROVE -> (prev == Gig.Status.PENDING_REVIEW || prev == Gig.Status.REJECTED || prev == Gig.Status.NEW)
                            && (g.getWorkDate() == null || !g.getWorkDate().isBefore(LocalDate.now(BISHKEK))) ? Gig.Status.ACTIVE : prev;
                    case FIX -> Gig.Status.REJECTED;
                    case REJECT -> Gig.Status.ARCHIVED;
                    case BLOCK -> Gig.Status.BLOCKED;
                    default -> prev;
                };
                if (next == prev && d == Decision.APPROVE) yield null;
                g.setStatus(next);
                g.setIsActive(next.visible());
                g.setStatusComment(d == Decision.APPROVE ? null : trim(comment));
                gigRepository.save(g);
                yield prev + " → " + next;
            }
            case SERVICE -> {
                WorkerOffer o = offerRepository.findById(id).orElseThrow(() -> notFound());
                WorkerOffer.Status prev = o.getStatus();
                WorkerOffer.Status next = switch (d) {
                    case APPROVE -> prev == WorkerOffer.Status.PENDING_REVIEW || prev == WorkerOffer.Status.REJECTED
                            ? WorkerOffer.Status.PUBLISHED : prev;
                    case FIX -> WorkerOffer.Status.REJECTED;
                    case REJECT -> WorkerOffer.Status.ARCHIVED;
                    case BLOCK -> WorkerOffer.Status.BLOCKED;
                    default -> prev;
                };
                if (next == prev && d == Decision.APPROVE) yield null;
                o.setStatus(next);
                o.setIsActive(next == WorkerOffer.Status.PUBLISHED);
                o.setStatusComment(d == Decision.APPROVE ? null : trim(comment));
                offerRepository.save(o);
                yield prev + " → " + next;
            }
            case COMPANY -> {
                Company c = companyRepository.findById(id).orElseThrow(() -> notFound());
                Company.Status prev = c.getStatus();
                Company.Status next = switch (d) {
                    case APPROVE -> prev == Company.Status.PENDING_REVIEW ? Company.Status.ACTIVE : prev;
                    case FIX -> Company.Status.PENDING_REVIEW;
                    case REJECT -> Company.Status.ARCHIVED;
                    case BLOCK -> Company.Status.BLOCKED;
                    default -> prev;
                };
                if (next == prev && d == Decision.APPROVE) yield null;
                c.setStatus(next);
                c.setStatusComment(d == Decision.APPROVE ? null : trim(comment));
                companyRepository.save(c);
                yield prev + " → " + next;
            }
            case USER -> {
                User u = userRepository.findById(id).orElseThrow(() -> notFound());
                if (d == Decision.BLOCK) {
                    yield ban(u, comment, until);
                }
                if (d == Decision.REJECT) throw new ConflictException("Человека можно только заблокировать или предупредить (на исправление)");
                yield null; // APPROVE — нарушений нет, FIX — только предупреждение сообщением
            }
        };
    }

    /** Снять блокировку модератора: объект возвращается скрытым (владелец включит сам), человек — разбанен */
    public String unblock(TargetType type, Long id) {
        return switch (type) {
            case VACANCY -> vacancyRepository.findById(id).filter(v -> v.getModerationStatus() == Vacancy.ModerationStatus.BLOCKED)
                    .map(v -> {
                        v.setModerationStatus(Vacancy.ModerationStatus.PAUSED);
                        v.setIsActive(false);
                        v.setModerationComment(null);
                        vacancyRepository.save(v);
                        return "BLOCKED → PAUSED";
                    }).orElse(null);
            case RESUME -> resumeRepository.findById(id).filter(r -> r.getModerationStatus() == Resume.ModerationStatus.BLOCKED)
                    .map(r -> {
                        r.setModerationStatus(Resume.ModerationStatus.PAUSED);
                        r.setIsActive(false);
                        r.setModerationComment(null);
                        resumeRepository.save(r);
                        return "BLOCKED → PAUSED";
                    }).orElse(null);
            case GIG -> gigRepository.findById(id).filter(g -> g.getStatus() == Gig.Status.BLOCKED).map(g -> {
                g.setStatus(Gig.Status.ARCHIVED);
                g.setIsActive(false);
                g.setStatusComment(null);
                gigRepository.save(g);
                return "BLOCKED → ARCHIVED";
            }).orElse(null);
            case SERVICE -> offerRepository.findById(id).filter(o -> o.getStatus() == WorkerOffer.Status.BLOCKED).map(o -> {
                o.setStatus(WorkerOffer.Status.PAUSED);
                o.setIsActive(false);
                o.setStatusComment(null);
                offerRepository.save(o);
                return "BLOCKED → PAUSED";
            }).orElse(null);
            case COMPANY -> companyRepository.findById(id).filter(c -> c.getStatus() == Company.Status.BLOCKED).map(c -> {
                c.setStatus(Company.Status.ACTIVE);
                c.setStatusComment(null);
                companyRepository.save(c);
                return "BLOCKED → ACTIVE";
            }).orElse(null);
            case USER -> userRepository.findById(id).filter(u -> Boolean.TRUE.equals(u.getIsBanned())).map(this::unban).orElse(null);
        };
    }

    public String ban(User u, String reason, LocalDateTime until) {
        boolean was = Boolean.TRUE.equals(u.getIsBanned());
        u.setIsBanned(true);
        u.setBannedUntil(until);
        u.setBanReason(trim(reason));
        userRepository.save(u);
        return (was ? "заблокирован" : "активен") + " → заблокирован" + (until == null ? " бессрочно" : " до " + until.toLocalDate());
    }

    /** Автор заблокирован: снимаем с ленты всё, что у него сейчас опубликовано */
    public int hideAllOf(User u) {
        int n = 0;
        for (Vacancy v : vacancyRepository.findByUser(u)) {
            if (!Boolean.TRUE.equals(v.getIsActive())) continue;
            v.setIsActive(false);
            if (v.getModerationStatus() == Vacancy.ModerationStatus.PUBLISHED) v.setModerationStatus(Vacancy.ModerationStatus.PAUSED);
            vacancyRepository.save(v);
            n++;
        }
        for (Resume r : resumeRepository.findByUser(u)) {
            if (!Boolean.TRUE.equals(r.getIsActive())) continue;
            r.setIsActive(false);
            if (r.getModerationStatus() == Resume.ModerationStatus.PUBLISHED) r.setModerationStatus(Resume.ModerationStatus.PAUSED);
            resumeRepository.save(r);
            n++;
        }
        for (Gig g : gigRepository.findByUser(u)) {
            if (!Boolean.TRUE.equals(g.getIsActive())) continue;
            g.setIsActive(false);
            g.setStatus(Gig.Status.ARCHIVED);
            gigRepository.save(g);
            n++;
        }
        offerRepository.findByUser(u).filter(o -> Boolean.TRUE.equals(o.getIsActive())).ifPresent(o -> {
            o.setIsActive(false);
            o.setStatus(WorkerOffer.Status.PAUSED);
            offerRepository.save(o);
        });
        return n;
    }

    public String unban(User u) {
        u.setIsBanned(false);
        u.setBannedUntil(null);
        u.setBanReason(null);
        userRepository.save(u);
        return "заблокирован → активен";
    }

    /** Название вида объекта для сообщений: «вакансия», «анкета»… */
    public static String noun(TargetType t) {
        return switch (t) {
            case VACANCY -> "вакансия";
            case RESUME -> "анкета";
            case GIG -> "разовое задание";
            case SERVICE -> "карточка услуг";
            case COMPANY -> "страница компании";
            case USER -> "аккаунт";
        };
    }

    /** Окончание по роду: вакансия/анкета/карточка/страница — ж., задание — ср., аккаунт — м. («заблокирован» + g) */
    public static String g(TargetType t) {
        return switch (t) {
            case GIG -> "о";
            case USER -> "";
            default -> "а";
        };
    }

    private static ResourceNotFoundException notFound() {
        return new ResourceNotFoundException("Объект уже удалён");
    }

    static String join(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isBlank()) continue;
            if (sb.length() > 0) sb.append("\n");
            sb.append(p.trim());
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    static boolean same(Object a, Object b) {
        return Objects.equals(a, b);
    }
}
