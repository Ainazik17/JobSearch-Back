package job.search.kg.dto.response.user;

import lombok.Data;

@Data
public class UserProfileResponse {
    private Long id;
    private Long telegramId;
    private String username;
    private String firstName;
    private String phone;
    /** Всего баллов: выводимые + подарочные */
    private Integer balance;
    /** Выводимые (реферальные) */
    private Integer cashBalance;
    /** Подарочные — только внутри WORK KG */
    private Integer giftBalance;
    private String referralCode;
}
