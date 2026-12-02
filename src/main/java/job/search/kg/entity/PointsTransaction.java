package job.search.kg.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "points_transactions")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PointsTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    @JsonIgnore
    private User user;

    @Column(name = "amount", nullable = false)
    private Integer amount; // + начисление, - списание

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false)
    private TransactionType type;

    @Column(name = "description")
    private String description;

    @Column(name = "related_id")
    private Long relatedId;

    /** Из какого кошелька / в какой кошелёк. Вывод на карту — только из CASH (проверяется и в БД). */
    @Enumerated(EnumType.STRING)
    @Column(name = "wallet", nullable = false, length = 10)
    private Wallet wallet = Wallet.CASH;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public enum TransactionType {
        REFERRAL,
        TASK,
        SEARCH_ACCESS,
        ADMIN_GRANT,
        REGISTRATION,
        SUBSCRIPTION,
        REFUND,
        WITHDRAWAL,
        BOOST,
        DEAL,       // подтверждённая работа (Сделки)
        PRO_BONUS,  // бонус за покупку WORK KG PRO (related_id = payments.id)
        REFERRAL_PRO, // 10% пригласившему с оплаты PRO другом (related_id = payments.id)
        CLAWBACK,    // списание бонуса / реферальных баллов при возврате платежа (related_id = payments.id)
        RATE_CHANGE  // пересчёт баланса при переходе на курс 100 баллов = 10 сом
    }

    public enum Wallet {
        CASH, // выводимые (реферальные) баллы
        GIFT  // подарочные: только внутри WORK KG
    }

    /** Куда по умолчанию зачисляются баллы этого типа. Выводимые — только реферальные 10% и возврат неудачного вывода. */
    public static Wallet creditWalletFor(TransactionType type) {
        return switch (type) {
            case REFERRAL_PRO, REFUND -> Wallet.CASH;
            default -> Wallet.GIFT;
        };
    }
}
