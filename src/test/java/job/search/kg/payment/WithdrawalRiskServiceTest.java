package job.search.kg.payment;

import job.search.kg.entity.User;
import job.search.kg.repo.UserRepository;
import job.search.kg.repo.WithdrawalRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WithdrawalRiskServiceTest {

    private final WithdrawalRepository withdrawals = mock(WithdrawalRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final WithdrawalRiskService risk = new WithdrawalRiskService(withdrawals, users);
    private User user;

    @BeforeEach
    void setUp() {
        user = new User();
        user.setId(1L);
        user.setCreatedAt(LocalDateTime.now().minusMonths(3));
    }

    @Test
    void normalWithdrawalGoesStraightToBank() {
        assertTrue(risk.reviewReasons(user, new BigDecimal("150"), "0700123456").isEmpty());
    }

    @Test
    void suspiciousWithdrawalsGoToReview() {
        user.setCreatedAt(LocalDateTime.now().minusDays(2));
        user.setReferralBlocked(true);
        when(withdrawals.countRecentByUser(eq(user), any())).thenReturn(2L);
        when(withdrawals.countOtherUsersWithPhone(eq("996700123456"), eq(user))).thenReturn(1L);
        when(users.countReferralPaymentsSince(eq(user), any())).thenReturn(6L);

        var reasons = risk.reviewReasons(user, new BigDecimal("500"), "0700123456");

        assertEquals(6, reasons.size(), reasons.toString());
    }
}
