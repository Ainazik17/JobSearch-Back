package job.search.kg.service.moderation;

import job.search.kg.dto.moderation.ModerationDtos.*;
import job.search.kg.dto.ops.OpsDtos.Person;
import job.search.kg.entity.*;
import job.search.kg.entity.ModerationCase.Decision;
import job.search.kg.entity.ModerationCase.TargetType;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.repo.*;
import job.search.kg.service.ops.OperatorPeopleService;
import job.search.kg.service.staff.AuditService;
import job.search.kg.telegram.TelegramService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ModerationServiceTest {

    private final ModerationCaseRepository cases = mock(ModerationCaseRepository.class);
    private final ComplaintRepository complaints = mock(ComplaintRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ModerationTargets targets = mock(ModerationTargets.class);
    private final OperatorPeopleService people = mock(OperatorPeopleService.class);
    private final AuditService audit = mock(AuditService.class);
    private final ModerationService service = new ModerationService(cases, complaints, users, mock(AdminRepository.class),
            mock(AdminAuditRepository.class), mock(VacancyRepository.class), mock(ResumeRepository.class), mock(GigRepository.class),
            mock(WorkerOfferRepository.class), mock(CompanyRepository.class), targets, people, audit, mock(TelegramService.class));

    private final Admin operator = Admin.builder().id(10L).email("op@x.kg").role(Admin.AdminRole.OPERATOR).isActive(true).build();
    private final Admin senior = Admin.builder().id(11L).email("s@x.kg").role(Admin.AdminRole.SENIOR_OPERATOR).isActive(true).build();
    private User reporter, owner;
    private ModerationCase open;

    @BeforeEach
    void setUp() {
        reporter = user(1L, 111L);
        owner = user(2L, 222L);
        when(users.findByTelegramId(111L)).thenReturn(Optional.of(reporter));
        when(users.findByTelegramId(222L)).thenReturn(Optional.of(owner));
        when(users.findById(2L)).thenReturn(Optional.of(owner));
        when(targets.info(eq(TargetType.VACANCY), eq(50L))).thenReturn(new ModerationTargets.Info(TargetType.VACANCY, 50L, true,
                "Курьер", "предоплата", "PUBLISHED", true, new Person(2L, 222L, "Автор", null, null, true, null), 2L, null, null));
        when(cases.saveAndFlush(any())).thenAnswer(i -> {
            ModerationCase c = i.getArgument(0);
            c.setId(900L);
            return c;
        });
        when(cases.save(any())).thenAnswer(i -> i.getArgument(0));
        open = new ModerationCase();
        open.setId(900L);
        open.setKind(ModerationCase.Kind.COMPLAINT);
        open.setTargetType(TargetType.VACANCY);
        open.setTargetId(50L);
        open.setReason(ModerationRules.COMPLAINTS);
        when(cases.findById(900L)).thenReturn(Optional.of(open));
        when(cases.findByTargetTypeAndTargetIdOrderByCreatedAtDesc(any(), any())).thenReturn(List.of(open));
        when(complaints.findForCase(any())).thenReturn(List.of());
    }

    private static User user(Long id, Long tg) {
        User u = new User();
        u.setId(id);
        u.setTelegramId(tg);
        return u;
    }

    @Test
    void complaintCreatesCaseAndCountsOncePerReporter() {
        when(cases.findOpenComplaint(TargetType.VACANCY, 50L)).thenReturn(Optional.empty());
        var r = service.complain(111L, new ComplaintRequest(TargetType.VACANCY, 50L, Complaint.Reason.PREPAYMENT, "просят 2000"));
        assertTrue(r.accepted());
        verify(complaints).save(any());

        when(cases.findOpenComplaint(TargetType.VACANCY, 50L)).thenReturn(Optional.of(open));
        when(complaints.existsByModerationCaseIdAndReporterId(900L, 1L)).thenReturn(true);
        assertFalse(service.complain(111L, new ComplaintRequest(TargetType.VACANCY, 50L, Complaint.Reason.FRAUD, null)).accepted());
    }

    @Test
    void cannotComplainAboutOwnListing() {
        assertThrows(IllegalArgumentException.class,
                () -> service.complain(222L, new ComplaintRequest(TargetType.VACANCY, 50L, Complaint.Reason.FRAUD, null)));
    }

    @Test
    void otherReasonNeedsText() {
        assertThrows(IllegalArgumentException.class,
                () -> service.complain(111L, new ComplaintRequest(TargetType.VACANCY, 50L, Complaint.Reason.OTHER, " ")));
    }

    @Test
    void dailyLimit() {
        when(complaints.countByReporterIdAndCreatedAtAfter(eq(1L), any())).thenReturn(10L);
        assertThrows(IllegalArgumentException.class,
                () -> service.complain(111L, new ComplaintRequest(TargetType.VACANCY, 50L, Complaint.Reason.FRAUD, null)));
    }

    @Test
    void thirdComplaintRaisesPriority() {
        open.setComplaintsCount(2);
        when(cases.findOpenComplaint(TargetType.VACANCY, 50L)).thenReturn(Optional.of(open));
        service.complain(111L, new ComplaintRequest(TargetType.VACANCY, 50L, Complaint.Reason.SPAM, null));
        assertEquals(ModerationCase.Priority.HIGH, open.getPriority());
        assertEquals(3, open.getComplaintsCount());
    }

    @Test
    void operatorCannotBlockButCanSendForFixWithReason() {
        assertThrows(AccessDeniedException.class,
                () -> service.decide(900L, new DecisionRequest(Decision.BLOCK, "мошенник", 7, false), operator));
        assertThrows(IllegalArgumentException.class,
                () -> service.decide(900L, new DecisionRequest(Decision.FIX, null, null, null), operator));
        when(targets.apply(TargetType.VACANCY, 50L, Decision.FIX, "уберите предоплату", null)).thenReturn("PUBLISHED → REJECTED");
        service.decide(900L, new DecisionRequest(Decision.FIX, "уберите предоплату", null, null), operator);
        assertEquals(ModerationCase.Status.RESOLVED, open.getStatus());
        verify(people).messageOwner(eq(owner), contains("уберите предоплату"));
        verify(audit).log(eq(operator), eq("MODERATION_FIX"), eq("VACANCY"), eq(50L), anyString(), eq("PUBLISHED → REJECTED"));
    }

    @Test
    void escalatedCaseOnlyForSenior() {
        service.escalate(900L, "похоже на схему", operator);
        assertEquals(ModerationCase.Status.ESCALATED, open.getStatus());
        assertThrows(AccessDeniedException.class,
                () -> service.decide(900L, new DecisionRequest(Decision.DISMISS, null, null, null), operator));
        assertThrows(ConflictException.class, () -> service.escalate(900L, null, operator));
    }

    @Test
    void seniorBlocksTemporarilyWithAuthor() {
        when(targets.ban(eq(owner), anyString(), any())).thenReturn("активен → заблокирован");
        service.decide(900L, new DecisionRequest(Decision.BLOCK, "мошенничество", 7, true), senior);
        assertEquals(Decision.BLOCK, open.getDecision());
        assertNotNull(open.getBlockUntil());
        assertTrue(open.getBlockUntil().isAfter(LocalDateTime.now().plusDays(6)));
        assertTrue(open.getAuthorBanned());
        verify(targets).apply(eq(TargetType.VACANCY), eq(50L), eq(Decision.BLOCK), eq("мошенничество"), any());
        verify(targets).hideAllOf(owner);
    }

    @Test
    void closedCaseCannotBeDecidedAgain() {
        open.setStatus(ModerationCase.Status.RESOLVED);
        assertThrows(ConflictException.class,
                () -> service.decide(900L, new DecisionRequest(Decision.APPROVE, null, null, null), senior));
    }

    @Test
    void expiredBlockIsLifted() {
        open.setDecision(Decision.BLOCK);
        open.setStatus(ModerationCase.Status.RESOLVED);
        open.setBlockUntil(LocalDateTime.now().minusMinutes(1));
        open.setAuthorBanned(true);
        owner.setIsBanned(true);
        when(cases.findBlocksToLift(any())).thenReturn(List.of(open));
        when(targets.owner(TargetType.VACANCY, 50L)).thenReturn(Optional.of(owner));
        service.liftExpiredBlocks();
        verify(targets).unblock(TargetType.VACANCY, 50L);
        verify(targets).unban(owner);
        assertNotNull(open.getBlockLiftedAt());
    }
}
