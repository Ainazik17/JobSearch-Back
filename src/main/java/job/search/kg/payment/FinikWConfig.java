package job.search.kg.payment;


import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "finik-withdraw")
@Data
public class FinikWConfig {

    private String apiKey;
    private String accountId;
    private String baseUrl;
    private String privateKeyPath;
    private String publicKeyPath;
    private String webhookURL;
    private String userId;

    /** Реквизиты отправителя (WORK KG) для fields.senderData в averspay-elqr / averspay-elqr-mbank */
    private Sender sender = new Sender();

    @Data
    public static class Sender {
        private String type;       // ИП | ОсОО | Другое
        private String shortName;  // сокращённое наименование для пользователя
        private String fullName;   // полное наименование при регистрации
        private String inn;
    }

}