package job.search.kg.service.support;

import job.search.kg.dto.support.SupportDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.MinioStorageService;
import job.search.kg.service.user.UserContactService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Техподдержка со стороны пользователя Mini App: обращения, переписка, вложения, повторное открытие, оценка.
 * Защита от спама: лимит открытых обращений, новых обращений в сутки, сообщений в час и повторов одного текста.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SupportService {

    static final int MAX_OPEN_TICKETS = 3;
    static final int MAX_TICKETS_PER_DAY = 5;
    static final int MAX_MESSAGES_PER_HOUR = 30;
    static final int MAX_ATTACHMENTS = 5;
    static final int MAX_TEXT = 4000;
    static final int REOPEN_DAYS = 14;
    static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    static final long MAX_VIDEO_BYTES = 50L * 1024 * 1024;

    private static final Map<String, String> IMAGE_TYPES = Map.of(
            "image/jpeg", ".jpg", "image/jpg", ".jpg", "image/png", ".png", "image/webp", ".webp",
            "image/heic", ".heic", "image/heif", ".heif", "image/gif", ".gif");
    private static final Map<String, String> VIDEO_TYPES = Map.of(
            "video/mp4", ".mp4", "video/quicktime", ".mov", "video/webm", ".webm", "video/3gpp", ".3gp",
            "video/x-m4v", ".m4v");

    public static final Map<SupportTicket.Category, CategoryInfo> CATEGORIES = new LinkedHashMap<>();

    static {
        put(SupportTicket.Category.REGISTRATION, "Проблема с регистрацией или входом", "🔑");
        put(SupportTicket.Category.VACANCY, "Проблема с размещением вакансии", "📢");
        put(SupportTicket.Category.JOB_SEARCH, "Проблема с поиском работы", "🔎");
        put(SupportTicket.Category.PAYMENT, "Проблема с оплатой тарифа", "💳");
        put(SupportTicket.Category.BONUS, "Проблема с бонусными баллами", "🎁");
        put(SupportTicket.Category.WITHDRAWAL, "Проблема с выводом средств", "💸");
        put(SupportTicket.Category.ACCOUNT, "Проблема с аккаунтом или профилем", "👤");
        put(SupportTicket.Category.OTHER, "Другая проблема", "💬");
    }

    private static void put(SupportTicket.Category c, String title, String emoji) {
        CATEGORIES.put(c, new CategoryInfo(c, title, emoji));
    }

    public static String title(SupportTicket.Category c) {
        return c == null ? "" : CATEGORIES.get(c).title();
    }

    private final UserRepository userRepository;
    private final SupportTicketRepository ticketRepository;
    private final SupportMessageRepository messageRepository;
    private final SupportAttachmentRepository attachmentRepository;
    private final MinioStorageService storage;
    private final UserContactService contactService;
    private final SupportNotifier notifier;

    @Value("${support.telegram-username:}")
    private String telegramUsername = "";

    // ---------- Справочник ----------

    @Transactional(readOnly = true)
    public SupportInfo info(Long telegramId) {
        User user = user(telegramId);
        String tg = telegramUsername() == null ? "" : telegramUsername().replaceFirst("^@", "").trim();
        return new SupportInfo(new ArrayList<>(CATEGORIES.values()), tg.isEmpty() ? null : tg,
                "Отвечаем в течение 30 минут в рабочее время, обычные вопросы решаем за 24 часа",
                (int) ticketRepository.countByUserAndUnreadForUserTrue(user));
    }

    // ---------- Вложения ----------

    public Uploaded upload(Long telegramId, MultipartFile file) throws Exception {
        User user = user(telegramId);
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("Выберите файл");
        String type = file.getContentType() == null ? "" : file.getContentType().split(";")[0].trim().toLowerCase(Locale.ROOT);
        SupportAttachment.Kind kind;
        String ext;
        if (IMAGE_TYPES.containsKey(type)) {
            kind = SupportAttachment.Kind.IMAGE;
            ext = IMAGE_TYPES.get(type);
            if (file.getSize() > MAX_IMAGE_BYTES) throw new IllegalArgumentException("Фото до 10 МБ");
        } else if (VIDEO_TYPES.containsKey(type)) {
            kind = SupportAttachment.Kind.VIDEO;
            ext = VIDEO_TYPES.get(type);
            if (file.getSize() > MAX_VIDEO_BYTES) throw new IllegalArgumentException("Видео до 50 МБ");
        } else {
            throw new IllegalArgumentException("Можно прикрепить фото (JPG, PNG) или видео (MP4, MOV)");
        }
        String key = storage.uploadSupportFile(file, user.getId(), ext);
        return new Uploaded(key, storage.resolveUrl(key), kind);
    }

    // ---------- Обращения ----------

    @Transactional
    public TicketView create(Long telegramId, CreateTicketRequest req) {
        User user = user(telegramId);
        if (req == null || req.category() == null) throw new IllegalArgumentException("Выберите категорию");
        String text = clean(req.description());
        if (text.length() < 5) throw new IllegalArgumentException("Опишите проблему подробнее");
        LocalDateTime now = LocalDateTime.now();

        if (ticketRepository.countByUserAndStatusIn(user, List.of(SupportTicket.Status.NEW, SupportTicket.Status.IN_PROGRESS,
                SupportTicket.Status.WAITING_USER)) >= MAX_OPEN_TICKETS) {
            throw new ConflictException("У вас уже " + MAX_OPEN_TICKETS + " открытых обращения. Дождитесь ответа или допишите в одно из них");
        }
        if (ticketRepository.countByUserAndCreatedAtAfter(user, now.minusHours(24)) >= MAX_TICKETS_PER_DAY) {
            throw new ConflictException("Слишком много обращений за сутки. Допишите в уже созданное обращение");
        }
        if (ticketRepository.existsByUserAndDescriptionAndCreatedAtAfter(user, text, now.minusHours(24))) {
            throw new ConflictException("Такое обращение уже отправлено — мы его видим и ответим");
        }

        SupportTicket t = new SupportTicket();
        t.setUser(user);
        t.setCategory(req.category());
        t.setStatus(SupportTicket.Status.NEW);
        t.setDescription(text);
        t.setUserName(fullName(user));
        t.setUserPhone(contactService.knownPhone(user));
        t.setUserUsername(user.getUsername());
        t.setCreatedAt(now);
        t.setUpdatedAt(now);
        t.setLastUserMessageAt(now);
        t.setUnreadForOperator(true);
        t.setUnreadForUser(false);
        ticketRepository.save(t);

        SupportMessage m = message(t, SupportMessage.Author.USER, text, now);
        attach(user, t, m, req.attachmentKeys());

        notifier.ticketCreated(t);
        log.info("Support ticket #{} created: user={}, category={}", t.getId(), telegramId, t.getCategory());
        return view(t);
    }

    @Transactional(readOnly = true)
    public List<TicketSummary> list(Long telegramId) {
        User user = user(telegramId);
        return ticketRepository.findByUserOrderByUpdatedAtDesc(user).stream()
                .map(t -> new TicketSummary(t.getId(), t.getCategory(), title(t.getCategory()), t.getStatus(),
                        preview(t.getDescription()), t.getCreatedAt(), t.getUpdatedAt(), Boolean.TRUE.equals(t.getUnreadForUser())))
                .toList();
    }

    @Transactional
    public TicketView get(Long telegramId, Long ticketId) {
        SupportTicket t = own(telegramId, ticketId);
        if (Boolean.TRUE.equals(t.getUnreadForUser())) {
            t.setUnreadForUser(false);
            ticketRepository.save(t);
        }
        return view(t);
    }

    @Transactional
    public TicketView reply(Long telegramId, Long ticketId, MessageRequest req) {
        User user = user(telegramId);
        SupportTicket t = lockOwn(user, ticketId);
        if (t.getStatus().isClosed()) {
            throw new ConflictException("Обращение закрыто. Откройте его повторно, если проблема осталась");
        }
        String text = clean(req == null ? null : req.text());
        boolean hasFiles = req != null && req.attachmentKeys() != null && !req.attachmentKeys().isEmpty();
        if (text.isEmpty() && !hasFiles) throw new IllegalArgumentException("Напишите сообщение");
        if (messageRepository.countUserMessagesSince(user.getId(), LocalDateTime.now().minusHours(1)) >= MAX_MESSAGES_PER_HOUR) {
            throw new ConflictException("Слишком много сообщений. Подождите ответа оператора");
        }
        LocalDateTime now = LocalDateTime.now();
        SupportMessage m = message(t, SupportMessage.Author.USER, text.isEmpty() ? null : text, now);
        attach(user, t, m, req.attachmentKeys());
        // Пользователь ответил на вопрос оператора — обращение снова в работе
        if (t.getStatus() == SupportTicket.Status.WAITING_USER) t.setStatus(SupportTicket.Status.IN_PROGRESS);
        t.setLastUserMessageAt(now);
        t.setUpdatedAt(now);
        t.setUnreadForOperator(true);
        ticketRepository.save(t);
        notifier.userReplied(t);
        return view(t);
    }

    @Transactional
    public TicketView reopen(Long telegramId, Long ticketId, MessageRequest req) {
        User user = user(telegramId);
        SupportTicket t = lockOwn(user, ticketId);
        if (!t.getStatus().isClosed()) return view(t);
        if (!canReopen(t)) throw new ConflictException("Обращение закрыто больше " + REOPEN_DAYS + " дней назад — создайте новое");
        LocalDateTime now = LocalDateTime.now();
        String text = clean(req == null ? null : req.text());
        message(t, SupportMessage.Author.SYSTEM, "Пользователь повторно открыл обращение", now);
        if (!text.isEmpty() || (req != null && req.attachmentKeys() != null && !req.attachmentKeys().isEmpty())) {
            SupportMessage m = message(t, SupportMessage.Author.USER, text.isEmpty() ? null : text, now);
            attach(user, t, m, req.attachmentKeys());
        }
        t.setStatus(SupportTicket.Status.NEW);
        t.setResolvedAt(null);
        t.setReopenCount(t.getReopenCount() + 1);
        t.setUpdatedAt(now);
        t.setLastUserMessageAt(now);
        t.setUnreadForOperator(true);
        ticketRepository.save(t);
        notifier.ticketReopened(t);
        return view(t);
    }

    @Transactional
    public TicketView rate(Long telegramId, Long ticketId, RateRequest req) {
        User user = user(telegramId);
        SupportTicket t = lockOwn(user, ticketId);
        if (t.getStatus() != SupportTicket.Status.RESOLVED) throw new ConflictException("Оценить можно решённое обращение");
        if (req == null || req.rating() == null || req.rating() < 1 || req.rating() > 5) {
            throw new IllegalArgumentException("Поставьте оценку от 1 до 5");
        }
        t.setRating(req.rating());
        String c = clean(req.comment());
        t.setRatingComment(c.isEmpty() ? null : (c.length() > 1000 ? c.substring(0, 1000) : c));
        t.setRatedAt(LocalDateTime.now());
        ticketRepository.save(t);
        return view(t);
    }

    // ---------- helpers ----------

    private TicketView view(SupportTicket t) {
        List<SupportMessage> msgs = messageRepository.findByTicketAndInternalFalseOrderByCreatedAtAsc(t);
        Map<Long, List<SupportAttachment>> files = byMessage(t);
        List<MessageView> views = msgs.stream().map(m -> toView(m, files, storage, false)).toList();
        return new TicketView(t.getId(), t.getCategory(), title(t.getCategory()), t.getStatus(), t.getCreatedAt(),
                t.getUpdatedAt(), t.getRating(), t.getStatus().isClosed() && canReopen(t),
                t.getStatus() == SupportTicket.Status.RESOLVED && t.getRating() == null, views);
    }

    Map<Long, List<SupportAttachment>> byMessage(SupportTicket t) {
        Map<Long, List<SupportAttachment>> map = new HashMap<>();
        for (SupportAttachment a : attachmentRepository.findByTicket(t)) {
            map.computeIfAbsent(a.getMessage().getId(), k -> new ArrayList<>()).add(a);
        }
        return map;
    }

    static MessageView toView(SupportMessage m, Map<Long, List<SupportAttachment>> files, MinioStorageService storage,
                              boolean forOperator) {
        String author = switch (m.getAuthorType()) {
            case USER -> "Вы";
            case OPERATOR -> forOperator && m.getAdmin() != null ? m.getAdmin().getName() : "Поддержка WORK KG";
            case SYSTEM -> "WORK KG";
        };
        if (forOperator && m.getAuthorType() == SupportMessage.Author.USER) author = "Пользователь";
        List<AttachmentView> att = files.getOrDefault(m.getId(), List.of()).stream()
                .map(a -> new AttachmentView(a.getId(), a.getKind(), safeUrl(storage, a.getObjectKey()), a.getContentType()))
                .toList();
        return new MessageView(m.getId(), m.getAuthorType(), author, m.getText(), Boolean.TRUE.equals(m.getInternal()),
                m.getCreatedAt(), att);
    }

    private static String safeUrl(MinioStorageService storage, String key) {
        try {
            return storage.resolveUrl(key);
        } catch (Exception e) {
            return null;
        }
    }

    private SupportMessage message(SupportTicket t, SupportMessage.Author author, String text, LocalDateTime at) {
        SupportMessage m = new SupportMessage();
        m.setTicket(t);
        m.setAuthorType(author);
        m.setText(text);
        m.setInternal(false);
        m.setCreatedAt(at);
        return messageRepository.save(m);
    }

    /** Прикрепить загруженные файлы. Ключ должен быть загружен этим пользователем и ещё не использован. */
    private void attach(User user, SupportTicket t, SupportMessage m, List<String> keys) {
        if (keys == null || keys.isEmpty()) return;
        if (keys.size() > MAX_ATTACHMENTS) throw new IllegalArgumentException("Не больше " + MAX_ATTACHMENTS + " файлов за раз");
        String prefix = "support/" + user.getId() + "/";
        for (String key : new LinkedHashSet<>(keys)) {
            if (key == null || !key.startsWith(prefix) || key.contains("..")) {
                throw new IllegalArgumentException("Файл не найден — прикрепите ещё раз");
            }
            if (attachmentRepository.existsByObjectKey(key)) continue;
            String ext = key.substring(key.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            boolean video = Set.of("mp4", "mov", "webm", "3gp", "m4v").contains(ext);
            SupportAttachment a = new SupportAttachment();
            a.setTicket(t);
            a.setMessage(m);
            a.setObjectKey(key);
            a.setKind(video ? SupportAttachment.Kind.VIDEO : SupportAttachment.Kind.IMAGE);
            a.setContentType(video ? "video/" + ext : "image/" + ext);
            a.setCreatedAt(LocalDateTime.now());
            attachmentRepository.save(a);
        }
    }

    private boolean canReopen(SupportTicket t) {
        LocalDateTime closed = t.getResolvedAt() != null ? t.getResolvedAt() : t.getUpdatedAt();
        return closed != null && closed.isAfter(LocalDateTime.now().minusDays(REOPEN_DAYS));
    }

    private User user(Long telegramId) {
        return userRepository.findByTelegramId(telegramId)
                .orElseThrow(() -> new ResourceNotFoundException("Пользователь не найден"));
    }

    private SupportTicket own(Long telegramId, Long ticketId) {
        return ticketRepository.findByIdAndUser(ticketId, user(telegramId))
                .orElseThrow(() -> new ResourceNotFoundException("Обращение не найдено"));
    }

    private SupportTicket lockOwn(User user, Long ticketId) {
        SupportTicket t = ticketRepository.findByIdForUpdate(ticketId)
                .orElseThrow(() -> new ResourceNotFoundException("Обращение не найдено"));
        if (!t.getUser().getId().equals(user.getId())) throw new ResourceNotFoundException("Обращение не найдено");
        return t;
    }

    static String clean(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() > MAX_TEXT) t = t.substring(0, MAX_TEXT);
        return t;
    }

    static String preview(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 120 ? t.substring(0, 117) + "…" : t;
    }

    static String fullName(User u) {
        String n = (Objects.toString(u.getFirstName(), "") + " " + Objects.toString(u.getLastName(), "")).trim();
        return n.isEmpty() ? null : n;
    }

    // ---------- Настройки (раздел «Настройки» админки; без них — значения из конфигурации) ----------

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private job.search.kg.service.settings.AppSettings appSettings;

    private String telegramUsername() {
        return appSettings == null ? telegramUsername : appSettings.getText("support.telegram-username");
    }
}
