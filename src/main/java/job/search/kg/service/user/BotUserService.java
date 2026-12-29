package job.search.kg.service.user;

import job.search.kg.dto.request.user.UserRegistrationRequest;
import job.search.kg.dto.request.user.UserUpdateRequest;
import job.search.kg.dto.response.user.UserProfileResponse;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.User;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.exceptions.UserAlreadyExistsException;
import job.search.kg.repo.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class BotUserService {
    private final UserRepository userRepository;
    private final job.search.kg.service.ops.OperatorPeopleService operatorPeopleService;
    private final BotReferralService botReferralService;
    private final BotPointsService pointsService;
    private final UserContactService userContactService;

    /** Сколько после регистрации ещё можно засчитать приглашение */
    private static final int LATE_REFERRAL_HOURS = 24;

    @Transactional(noRollbackFor = UserAlreadyExistsException.class)
    public User registerUser(UserRegistrationRequest request) {
        if (userRepository.existsByTelegramId(request.getTelegramId())) {
            attachLateReferral(request);
            throw new UserAlreadyExistsException("Пользователь уже существует");
        }

        User user = new User();
        user.setTelegramId(request.getTelegramId());
        user.setUsername(request.getUsername());
        user.setFirstName(request.getFirstName());
        user.setLastName(request.getLastName());
        user.setPhone(request.getPhone());
        user.setLanguage(request.getLanguage());
        user.setReferralCode("ref_" + UUID.randomUUID().toString().substring(0, 8));

        userRepository.save(user);
        // Анкета / компания, которую оператор создал на этот номер до регистрации, — теперь его
        operatorPeopleService.linkPlaceholders(user);

        pointsService.addPoints(user.getTelegramId(), 100, PointsTransaction.TransactionType.REGISTRATION, "Registration");
        applyReferral(user, request.getReferralCode());

        return user;
    }

    private void applyReferral(User user, String code) {
        if (code == null || code.isBlank()) return;
        userRepository.findByReferralCode(code)
                .filter(referrer -> !referrer.getId().equals(user.getId()))
                .ifPresent(referrer -> {
                    user.setReferrer(referrer);
                    userRepository.save(user);
                    botReferralService.processReferral(referrer.getTelegramId(), user.getTelegramId());
                });
    }

    /**
     * Друг пришёл по ссылке, но открыл приложение раньше, чем отправил боту номер: приложение уже создало
     * его без кода, а код приходит вторым запросом. Засчитываем, если аккаунту меньше суток и пригласившего ещё нет.
     */
    private void attachLateReferral(UserRegistrationRequest request) {
        if (request.getReferralCode() == null || request.getReferralCode().isBlank()) return;
        userRepository.findByTelegramIdForUpdate(request.getTelegramId())
                .filter(u -> u.getReferrer() == null)
                .filter(u -> u.getCreatedAt() != null
                        && u.getCreatedAt().isAfter(java.time.LocalDateTime.now().minusHours(LATE_REFERRAL_HOURS)))
                .ifPresent(u -> applyReferral(u, request.getReferralCode()));
    }

    @Transactional(readOnly = true)
    public User getUserByTelegramId(Long telegramId) {
        return userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getUserProfile(Long telegramId) {
        User user = getUserByTelegramId(telegramId);

        UserProfileResponse response = new UserProfileResponse();
        response.setId(user.getId());
        response.setTelegramId(user.getTelegramId());
        response.setUsername(user.getUsername());
        response.setFirstName(user.getFirstName());
        // номер мог быть указан только в вакансии/резюме — подставим его в формы подработки
        response.setPhone(userContactService.knownPhone(user));
        response.setBalance(user.getBalance() + user.getGiftBalance());
        response.setCashBalance(user.getBalance());
        response.setGiftBalance(user.getGiftBalance());
        response.setReferralCode(user.getReferralCode());

        return response;
    }

    @Transactional
    public void updateLanguage(Long telegramId, User.Language language) {
        User user = getUserByTelegramId(telegramId);
        user.setLanguage(language);
        userRepository.save(user);
    }

    @Transactional
    public void updateUser(Long telegramId, UserUpdateRequest request) {
        User user = getUserByTelegramId(telegramId);

        if (request.getFirstName() != null) {
            user.setFirstName(request.getFirstName());
        }
        if (request.getLastName() != null) {
            user.setLastName(request.getLastName());
        }
        if (request.getUsername() != null) {
            // Mini App присылает актуальный username из Telegram: пустая строка — username удалён
            String u = request.getUsername().trim().replaceFirst("^@", "");
            user.setUsername(u.isEmpty() ? null : u);
        }
        boolean phoneChanged = false;
        if (request.getPhone() != null) {
            String p = UserContactService.normalize(request.getPhone());
            if (p != null && !p.equals(UserContactService.normalize(user.getPhone()))) {
                user.setPhone(p);
                phoneChanged = true;
            }
        }
        if (request.getLanguage() != null) {
            user.setLanguage(User.Language.valueOf(request.getLanguage().toUpperCase()));
        }

        userRepository.save(user);
        if (phoneChanged) operatorPeopleService.linkPlaceholders(user);
    }
}
