package job.search.kg.service.ops;

import job.search.kg.dto.ops.OpsDtos.Owner;
import job.search.kg.dto.ops.OpsDtos.Person;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.staff.AuditService;
import job.search.kg.service.user.UserContactService;
import job.search.kg.telegram.TelegramService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Люди для операторов: поиск, предварительные пользователи (до регистрации) и их перенос на настоящий аккаунт,
 * когда человек заходит в бот с тем же номером телефона.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OperatorPeopleService {

    private final UserRepository userRepository;
    private final ResumeRepository resumeRepository;
    private final VacancyRepository vacancyRepository;
    private final CompanyRepository companyRepository;
    private final GigRepository gigRepository;
    private final WorkerOfferRepository offerRepository;
    private final AuditService audit;
    private final TelegramService telegram;

    @Value("${support.telegram-username:}")
    private String supportContact = "";

    @Transactional(readOnly = true)
    public List<Person> search(String q) {
        if (q == null || q.trim().length() < 2) return List.of();
        String s = q.trim().replaceFirst("^@", "");
        String digits = s.replaceAll("\\D", "");
        if (digits.length() == 10 && digits.startsWith("0")) digits = "996" + digits.substring(1);
        Long tg = null;
        if (digits.length() >= 5 && digits.length() <= 15 && digits.equals(s.replaceAll("[\\s+]", ""))) {
            try {
                tg = Long.parseLong(digits);
            } catch (NumberFormatException ignored) {
            }
        }
        return userRepository.searchPeople("%" + s.toLowerCase(Locale.ROOT) + "%", digits.length() >= 4 ? digits : "", tg,
                PageRequest.of(0, 20)).stream().map(OperatorPeopleService::person).toList();
    }

    /** Существующий пользователь по id, иначе — по номеру телефона, иначе — новый предварительный */
    @Transactional
    public User resolveOwner(Owner owner, Admin by) {
        if (owner == null) throw new IllegalArgumentException("Укажите, чья это анкета: найдите человека или введите ФИО и телефон");
        if (owner.userId() != null) {
            User u = userRepository.findById(owner.userId()).orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
            if (u.getMergedIntoUserId() != null) {
                return userRepository.findById(u.getMergedIntoUserId()).orElseThrow();
            }
            return u;
        }
        String phone = UserContactService.normalize(owner.phone());
        if (phone == null) throw new IllegalArgumentException("Укажите номер телефона в формате 0700 123 456");
        if (owner.fullName() == null || owner.fullName().isBlank()) throw new IllegalArgumentException("Укажите ФИО");

        // Уже есть человек с этим номером — используем его, дубль не создаём
        Optional<User> existing = userRepository.findByPhoneDigits(phone.substring(1)).stream().findFirst();
        if (existing.isPresent()) return existing.get();

        String[] parts = owner.fullName().trim().split("\\s+", 2);
        User u = new User();
        u.setTelegramId(User.PLACEHOLDER_TELEGRAM_BASE - System.currentTimeMillis() * 1000 - ThreadLocalRandom.current().nextInt(1000));
        u.setFirstName(parts[0]);
        u.setLastName(parts.length > 1 ? parts[1] : null);
        u.setPhone(phone);
        u.setLanguage(User.Language.RU);
        u.setReferralCode("op_" + UUID.randomUUID().toString().substring(0, 10));
        u.setCreatedByAdminId(by.getId());
        userRepository.save(u);
        audit.log(by, "USER_PLACEHOLDER_CREATE", "USER", u.getId(), owner.fullName().trim() + ", " + phone);
        return u;
    }

    /** Владелец объявления: работодатель из раздела «Работодатели» или человек (найденный / новый по телефону) */
    @Transactional
    public User ownerOf(Long companyId, Owner owner, Admin by) {
        if (companyId == null) return resolveOwner(owner, by);
        Company c = companyRepository.findById(companyId).orElseThrow(() -> new ResourceNotFoundException("Работодатель не найден"));
        if (c.getStatus() == Company.Status.BLOCKED || c.getStatus() == Company.Status.ARCHIVED) {
            throw new job.search.kg.exceptions.ConflictException("Работодатель заблокирован или в архиве");
        }
        return c.getUser();
    }

    /**
     * Человек зашёл в бот / Mini App с номером: переносим на его аккаунт всё, что оператор создал на этот номер.
     * Вызывается при регистрации и при обновлении номера в профиле.
     */
    @Transactional
    public void linkPlaceholders(User real) {
        if (real == null || real.isPlaceholder()) return;
        String phone = UserContactService.normalize(real.getPhone());
        if (phone == null) return;
        List<User> found = userRepository.findPlaceholdersByPhone(phone);
        if (found.isEmpty()) return;
        List<String> moved = new ArrayList<>();
        for (User p : found) {
            for (Resume r : resumeRepository.findByUser(p)) {
                r.setUser(real);
                resumeRepository.save(r);
                moved.add("анкета «" + r.getName() + "»");
            }
            for (Vacancy v : vacancyRepository.findByUser(p)) {
                v.setUser(real);
                vacancyRepository.save(v);
                moved.add("вакансия «" + v.getTitle() + "»");
            }
            for (Gig g : gigRepository.findByUser(p)) {
                g.setUser(real);
                gigRepository.save(g);
                moved.add("задание «" + g.getTitle() + "»");
            }
            companyRepository.findByUser(p).ifPresent(c -> {
                if (companyRepository.findByUser(real).isEmpty()) {
                    c.setUser(real);
                    companyRepository.save(c);
                    moved.add("компания «" + c.getName() + "»");
                }
            });
            offerRepository.findByUser(p).ifPresent(o -> {
                if (offerRepository.findByUser(real).isEmpty()) {
                    o.setUser(real);
                    offerRepository.save(o);
                    moved.add("услуга");
                }
            });
            p.setMergedIntoUserId(real.getId());
            userRepository.save(p);
            audit.log(null, "USER_LINK", "USER", real.getId(),
                    "Предварительный пользователь #" + p.getId() + " перенесён на аккаунт по номеру " + phone + ": " + String.join(", ", moved));
        }
        if (!moved.isEmpty()) {
            Long tg = real.getTelegramId();
            String text = "👋 Оператор WORK KG ранее создал для вас: " + String.join(", ", moved) +
                    ".\nТеперь это привязано к вашему аккаунту — смотрите в профиле.\n\nЕсли это не вы или вы не давали согласие — напишите в поддержку.";
            AfterCommit.run(() -> notifyWithSupport(tg, text));
        }
        log.info("Linked {} placeholder(s) to user {} by phone", found.size(), real.getId());
    }

    /** Сообщение человеку о записи, созданной оператором, с кнопкой «Это не я» (ведёт в поддержку) */
    public void notifyCreated(User owner, String what) {
        if (owner.isPlaceholder()) return; // напишем, когда человек зайдёт в бот
        Long tg = owner.getTelegramId();
        String text = "📝 Оператор WORK KG создал для вас " + what + " с вашего согласия.\n" +
                "Проверьте её в профиле. Если это не вы или вы не давали согласие — нажмите «Это не я».";
        AfterCommit.run(() -> notifyWithSupport(tg, text));
    }

    /** Сообщение владельцу с кнопкой «Написать в поддержку» (предварительным — не шлём) */
    public void messageOwner(User owner, String text) {
        if (owner == null || owner.isPlaceholder()) return;
        Long tg = owner.getTelegramId();
        AfterCommit.run(() -> notifyWithSupport(tg, text, "Написать в поддержку"));
    }

    private void notifyWithSupport(Long tg, String text) {
        notifyWithSupport(tg, text, "Это не я — написать в поддержку");
    }

    private void notifyWithSupport(Long tg, String text, String button) {
        String contact = supportContact() == null ? "" : supportContact().replaceFirst("^@", "").trim();
        if (contact.isEmpty()) telegram.sendMessage(tg, text);
        else telegram.sendMessageWithButton(tg, text, button, "https://t.me/" + contact);
    }

    public static Person person(User u) {
        String name = (Objects.toString(u.getFirstName(), "") + " " + Objects.toString(u.getLastName(), "")).trim();
        return new Person(u.getId(), u.isPlaceholder() ? null : u.getTelegramId(), name.isEmpty() ? null : name,
                u.getUsername(), u.getPhone(), !u.isPlaceholder(), u.getCreatedAt());
    }

    // ---------- Настройки (раздел «Настройки» админки; без них — значения из конфигурации) ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    private String supportContact() {
        return appSettings == null ? supportContact : appSettings.getText("support.telegram-username");
    }
}
