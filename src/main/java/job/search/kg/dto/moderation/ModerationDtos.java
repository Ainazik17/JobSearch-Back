package job.search.kg.dto.moderation;

import job.search.kg.dto.ops.OpsDtos.HistoryItem;
import job.search.kg.dto.ops.OpsDtos.Person;
import job.search.kg.entity.Complaint;
import job.search.kg.entity.ModerationCase;
import job.search.kg.service.moderation.ModerationTargets;

import java.time.LocalDateTime;
import java.util.List;

public final class ModerationDtos {

    private ModerationDtos() {
    }

    /** Жалоба из приложения */
    public record ComplaintRequest(ModerationCase.TargetType targetType, Long targetId, Complaint.Reason reason, String text) {
    }

    public record ComplaintResult(boolean accepted, String message) {
    }

    public record CaseRow(Long id, ModerationCase.Kind kind, ModerationCase.TargetType targetType, Long targetId,
                          String targetTitle, String targetStatus, boolean targetVisible, String ownerName,
                          String reason, String reasonTitle, String details, ModerationCase.Status status,
                          ModerationCase.Priority priority, int complaintsCount, ModerationCase.Decision decision,
                          String resolvedByName, LocalDateTime resolvedAt, LocalDateTime createdAt) {
    }

    public record ComplaintRow(Long id, Person reporter, Complaint.Reason reason, String reasonTitle, String text,
                               LocalDateTime createdAt) {
    }

    public record CaseView(CaseRow row, ModerationTargets.Info target, List<ComplaintRow> complaints, List<CaseRow> related,
                           String escalatedByName, LocalDateTime escalatedAt, String escalateComment,
                           String decisionComment, LocalDateTime blockUntil, boolean authorBanned,
                           List<HistoryItem> history) {
    }

    /** decision: APPROVE / FIX / REJECT / BLOCK / DISMISS; blockDays — null бессрочно; banAuthor — заблокировать и автора */
    public record DecisionRequest(ModerationCase.Decision decision, String comment, Integer blockDays, Boolean banAuthor) {
    }

    public record EscalateRequest(String comment) {
    }

    /** Ожидает проверки публикации (анкеты, вакансии, задания, услуги, компании) */
    public record ReviewItem(ModerationCase.TargetType type, Long id, String title, String ownerName, String createdByName,
                             String comment, LocalDateTime createdAt) {
    }

    public record ReviewDecision(ModerationCase.TargetType type, Long id, ModerationCase.Decision decision, String comment) {
    }

    public record Counts(long complaints, long suspicious, long duplicates, long escalated, long pendingReview) {
    }
}
