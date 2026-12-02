package job.search.kg.dto.support;

import job.search.kg.entity.SupportAttachment;
import job.search.kg.entity.SupportMessage;
import job.search.kg.entity.SupportTicket;

import java.time.LocalDateTime;
import java.util.List;

/** DTO техподдержки (Mini App и админка) */
public final class SupportDtos {
    private SupportDtos() {
    }

    // ---------- Запросы ----------
    public record CreateTicketRequest(SupportTicket.Category category, String description, List<String> attachmentKeys) {
    }

    public record MessageRequest(String text, List<String> attachmentKeys) {
    }

    public record RateRequest(Integer rating, String comment) {
    }

    public record OperatorReplyRequest(String text, SupportTicket.Status status) {
    }

    public record NoteRequest(String text) {
    }

    public record StatusRequest(SupportTicket.Status status, String comment) {
    }

    public record AssignRequest(Long adminId) {
    }

    public record CreateOperatorRequest(String email, String name, String password) {
    }

    // ---------- Ответы ----------
    public record CategoryInfo(SupportTicket.Category code, String title, String emoji) {
    }

    public record SupportInfo(List<CategoryInfo> categories, String telegramUsername, String responseTime,
                              int unread) {
    }

    public record Uploaded(String key, String url, SupportAttachment.Kind kind) {
    }

    public record AttachmentView(Long id, SupportAttachment.Kind kind, String url, String contentType) {
    }

    public record MessageView(Long id, SupportMessage.Author author, String authorName, String text, boolean internal,
                              LocalDateTime createdAt, List<AttachmentView> attachments) {
    }

    /** Для пользователя */
    public record TicketSummary(Long id, SupportTicket.Category category, String categoryTitle, SupportTicket.Status status,
                                String preview, LocalDateTime createdAt, LocalDateTime updatedAt, boolean unread) {
    }

    public record TicketView(Long id, SupportTicket.Category category, String categoryTitle, SupportTicket.Status status,
                             LocalDateTime createdAt, LocalDateTime updatedAt, Integer rating, boolean canReopen,
                             boolean canRate, List<MessageView> messages) {
    }

    /** Для оператора */
    public record AdminTicketRow(Long id, SupportTicket.Category category, String categoryTitle, SupportTicket.Status status,
                                 Long telegramId, String userName, String userPhone, String userUsername,
                                 Long assignedId, String assignedName, String preview,
                                 LocalDateTime createdAt, LocalDateTime updatedAt, LocalDateTime firstResponseAt,
                                 boolean unread, boolean firstResponseOverdue, boolean resolveOverdue, Integer rating) {
    }

    public record AuditView(Long id, String adminEmail, String action, String details, LocalDateTime createdAt) {
    }

    public record AdminTicketView(AdminTicketRow ticket, Integer reopenCount, String ratingComment,
                                  List<MessageView> messages, List<AuditView> audit) {
    }

    public record OperatorView(Long id, String email, String name, String role, Boolean active) {
    }

    public record SupportStats(long newCount, long inProgress, long waitingUser, long resolved, long rejected,
                               long firstResponseOverdue, long resolveOverdue,
                               Double avgFirstResponseMinutes, Double avgRating) {
    }
}
