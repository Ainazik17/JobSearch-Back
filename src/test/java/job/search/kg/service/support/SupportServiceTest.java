package job.search.kg.service.support;

import job.search.kg.dto.support.SupportDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.*;
import job.search.kg.service.MinioStorageService;
import job.search.kg.service.user.UserContactService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SupportServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final SupportTicketRepository tickets = mock(SupportTicketRepository.class);
    private final SupportMessageRepository messages = mock(SupportMessageRepository.class);
    private final SupportAttachmentRepository attachments = mock(SupportAttachmentRepository.class);
    private final SupportNotifier notifier = mock(SupportNotifier.class);
    private final SupportService service = new SupportService(users, tickets, messages, attachments,
            mock(MinioStorageService.class), mock(UserContactService.class), notifier);
    private User user;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(5L);
        user.setTelegramId(500L);
        user.setFirstName("Айбек");
        when(users.findByTelegramId(500L)).thenReturn(Optional.of(user));
        when(tickets.save(any())).thenAnswer(i -> {
            SupportTicket t = i.getArgument(0);
            if (t.getId() == null) t.setId(77L);
            return t;
        });
        when(messages.save(any())).thenAnswer(i -> {
            SupportMessage m = i.getArgument(0);
            m.setId(1L);
            return m;
        });
    }

    @Test
    void createsTicketAndNotifies() {
        var v = service.create(500L, new CreateTicketRequest(SupportTicket.Category.PAYMENT, "Оплатил PRO, не включился",
                List.of("support/5/a.jpg")));
        assertEquals(77L, v.id());
        assertEquals(SupportTicket.Status.NEW, v.status());
        verify(attachments).save(argThat(a -> a.getObjectKey().equals("support/5/a.jpg") && a.getKind() == SupportAttachment.Kind.IMAGE));
        verify(notifier).ticketCreated(any());
    }

    @Test
    void rejectsForeignAttachment() {
        assertThrows(IllegalArgumentException.class, () -> service.create(500L, new CreateTicketRequest(
                SupportTicket.Category.OTHER, "Что-то сломалось", List.of("support/6/b.jpg"))));
    }

    @Test
    void antiSpamLimits() {
        when(tickets.countByUserAndStatusIn(eq(user), any())).thenReturn(3L);
        assertThrows(ConflictException.class, () -> service.create(500L,
                new CreateTicketRequest(SupportTicket.Category.OTHER, "Ещё одна проблема", null)));

        when(tickets.countByUserAndStatusIn(eq(user), any())).thenReturn(0L);
        when(tickets.existsByUserAndDescriptionAndCreatedAtAfter(eq(user), eq("Повтор текста"), any())).thenReturn(true);
        assertThrows(ConflictException.class, () -> service.create(500L,
                new CreateTicketRequest(SupportTicket.Category.OTHER, "Повтор текста", null)));
    }

    @Test
    void cannotReadSomeoneElsesTicket() {
        when(tickets.findByIdAndUser(9L, user)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.get(500L, 9L));
    }

    @Test
    void userReplyReturnsTicketToWork() {
        SupportTicket t = ticket(SupportTicket.Status.WAITING_USER);
        service.reply(500L, 77L, new MessageRequest("Вот скрин", null));
        assertEquals(SupportTicket.Status.IN_PROGRESS, t.getStatus());
        assertTrue(t.getUnreadForOperator());
    }

    @Test
    void closedTicketNeedsReopenAndCanBeRated() {
        SupportTicket t = ticket(SupportTicket.Status.RESOLVED);
        t.setResolvedAt(LocalDateTime.now().minusDays(1));
        assertThrows(ConflictException.class, () -> service.reply(500L, 77L, new MessageRequest("ещё вопрос", null)));
        service.rate(500L, 77L, new RateRequest(5, "Спасибо"));
        assertEquals(5, t.getRating());
        service.reopen(500L, 77L, new MessageRequest("Снова не работает", null));
        assertEquals(SupportTicket.Status.NEW, t.getStatus());
        assertEquals(1, t.getReopenCount());
    }

    @Test
    void firstResponseSlaUsesWorkingHours() {
        AdminSupportService admin = new AdminSupportService(tickets, messages, attachments, mock(SupportAuditRepository.class),
                mock(AdminRepository.class), mock(MinioStorageService.class), notifier, service, mock(PasswordEncoder.class));
        LocalDateTime day = LocalDateTime.of(2026, 12, 2, 0, 0);
        assertEquals(day.withHour(10).withMinute(30), admin.firstResponseDue(day.withHour(10)));
        assertEquals(day.withHour(9).withMinute(30), admin.firstResponseDue(day.withHour(3)));          // ночью — от начала дня
        assertEquals(day.plusDays(1).withHour(9).withMinute(30), admin.firstResponseDue(day.withHour(22)));
        assertEquals(day.plusDays(1).withHour(9).withMinute(10), admin.firstResponseDue(day.withHour(20).withMinute(40)));
    }

    private SupportTicket ticket(SupportTicket.Status status) {
        SupportTicket t = new SupportTicket();
        t.setId(77L);
        t.setUser(user);
        t.setStatus(status);
        t.setCategory(SupportTicket.Category.OTHER);
        t.setCreatedAt(LocalDateTime.now().minusDays(2));
        t.setUpdatedAt(LocalDateTime.now().minusDays(1));
        when(tickets.findByIdForUpdate(77L)).thenReturn(Optional.of(t));
        return t;
    }
}
