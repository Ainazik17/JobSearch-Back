package job.search.kg.dto.response.user;

import job.search.kg.entity.PointsTransaction;
import lombok.Data;

import java.util.List;

@Data
public class BalanceResponse {
    /** Всего: выводимые + подарочные (для совместимости со старыми клиентами) */
    private Integer balance;
    /** Выводимые (реферальные) баллы */
    private Integer cashBalance;
    /** Подарочные баллы — только внутри WORK KG */
    private Integer giftBalance;
    /** Реферальные баллы на удержании (недавние, ещё возможен возврат платежа) */
    private Integer heldPoints;
    /** Можно вывести прямо сейчас */
    private Integer withdrawablePoints;
    private Integer holdDays;
    private Integer pointsPerSom;
    private List<PointsTransaction> transactions;
}
