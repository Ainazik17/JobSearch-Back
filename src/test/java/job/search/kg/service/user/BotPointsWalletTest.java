package job.search.kg.service.user;

import jakarta.persistence.EntityManager;
import job.search.kg.entity.PointsTransaction;
import job.search.kg.entity.PointsTransaction.TransactionType;
import job.search.kg.entity.PointsTransaction.Wallet;
import job.search.kg.entity.User;
import job.search.kg.exceptions.InsufficientBalanceException;
import job.search.kg.payment.WithdrawalRiskService;
import job.search.kg.payment.WithdrawalService;
import job.search.kg.repo.PointsTransactionRepository;
import job.search.kg.repo.UserRepository;
import job.search.kg.telegram.TelegramService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BotPointsWalletTest {

    private final UserRepository users = mock(UserRepository.class);
    private final PointsTransactionRepository txs = mock(PointsTransactionRepository.class);
    private final WithdrawalService withdrawals = mock(WithdrawalService.class);
    private final PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
    private final BotPointsService service = new BotPointsService(users, txs, mock(TelegramService.class),
            mock(BotSubscriptionService.class), withdrawals, mock(WithdrawalRiskService.class), tm);
    private User user;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
        when(tm.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        user = new User();
        user.setId(1L);
        user.setTelegramId(100L);
        user.setLanguage(User.Language.RU);
        user.setBalance(0);
        user.setGiftBalance(0);
        when(users.findByTelegramIdForUpdate(100L)).thenReturn(Optional.of(user));
        when(users.findByTelegramId(100L)).thenReturn(Optional.of(user));
        when(users.findByIdForUpdate(1L)).thenReturn(Optional.of(user));
        when(txs.save(any())).thenAnswer(i -> withId(i.getArgument(0)));
        when(txs.saveAndFlush(any())).thenAnswer(i -> withId(i.getArgument(0)));
        when(txs.sumReferralSince(any(), any())).thenReturn(0);
    }

    private static PointsTransaction withId(PointsTransaction t) {
        t.setId(10L);
        return t;
    }

    @Test
    void onlyReferralRewardsAndWithdrawalRefundsAreWithdrawable() {
        assertEquals(Wallet.CASH, PointsTransaction.creditWalletFor(TransactionType.REFERRAL_PRO));
        assertEquals(Wallet.CASH, PointsTransaction.creditWalletFor(TransactionType.REFUND));
        for (TransactionType t : List.of(TransactionType.PRO_BONUS, TransactionType.REGISTRATION, TransactionType.TASK,
                TransactionType.DEAL, TransactionType.REFERRAL, TransactionType.ADMIN_GRANT)) {
            assertEquals(Wallet.GIFT, PointsTransaction.creditWalletFor(t), t.name());
        }
    }

    @Test
    void proBonusGoesToGiftWallet() {
        service.addPoints(100L, 1500, TransactionType.PRO_BONUS, "bonus", 42L);
        assertEquals(1500, user.getGiftBalance());
        assertEquals(0, user.getBalance());
        ArgumentCaptor<PointsTransaction> c = ArgumentCaptor.forClass(PointsTransaction.class);
        verify(txs).saveAndFlush(c.capture());
        assertEquals(Wallet.GIFT, c.getValue().getWallet());
    }

    @Test
    void internalPurchaseSpendsGiftFirstThenCash() {
        user.setGiftBalance(150);
        user.setBalance(1000);
        service.deductPoints(100L, 200, TransactionType.BOOST, "boost");
        assertEquals(0, user.getGiftBalance());
        assertEquals(950, user.getBalance());
        ArgumentCaptor<PointsTransaction> c = ArgumentCaptor.forClass(PointsTransaction.class);
        verify(txs, times(2)).save(c.capture());
        assertEquals(-150, c.getAllValues().get(0).getAmount());
        assertEquals(Wallet.GIFT, c.getAllValues().get(0).getWallet());
        assertEquals(-50, c.getAllValues().get(1).getAmount());
        assertEquals(Wallet.CASH, c.getAllValues().get(1).getWallet());
    }

    @Test
    void deductCannotBeUsedForWithdrawal() {
        user.setGiftBalance(5000);
        assertThrows(IllegalArgumentException.class,
                () -> service.deductPoints(100L, 1000, TransactionType.WITHDRAWAL, "x"));
        assertEquals(5000, user.getGiftBalance());
    }

    @Test
    void giftPointsCannotBeWithdrawn() {
        user.setGiftBalance(3000);
        user.setBalance(200);
        var e = assertThrows(InsufficientBalanceException.class,
                () -> service.withdrawPointsToMoney(100L, 1000, "svc", "+996700000000"));
        assertTrue(e.getMessage().contains("Подарочные"));
        assertEquals(3000, user.getGiftBalance());
        assertEquals(200, user.getBalance());
        verifyNoInteractions(withdrawals);
    }

    @Test
    void freshReferralPointsAreOnHold() {
        user.setBalance(1500);
        when(txs.sumReferralSince(any(), any())).thenReturn(990);
        assertEquals(510, service.getWithdrawalInfo(100L).getCurrentPoints());
        var e = assertThrows(InsufficientBalanceException.class,
                () -> service.withdrawPointsToMoney(100L, 1000, "svc", "+996700000000"));
        assertTrue(e.getMessage().contains("станут доступны"));
        assertEquals(1500, user.getBalance());
    }

    @Test
    void minimumWithdrawalIs1000Points() {
        user.setBalance(5000);
        assertThrows(IllegalArgumentException.class,
                () -> service.withdrawPointsToMoney(100L, 999, "svc", "+996700000000"));
    }

    @Test
    void clawbackTakesWhatIsLeftAndReportsShortfall() {
        user.setGiftBalance(1200);
        user.setBalance(100);
        int shortfall = service.clawback(1L, 1500, "refund", 42L, Wallet.GIFT, Wallet.CASH);
        assertEquals(200, shortfall);
        assertEquals(0, user.getGiftBalance());
        assertEquals(0, user.getBalance());
    }
}
