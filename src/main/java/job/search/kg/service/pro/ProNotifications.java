package job.search.kg.service.pro;

import job.search.kg.entity.Subscription;
import job.search.kg.entity.User;
import job.search.kg.telegram.TelegramService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Сообщения в Telegram о PRO. Вызываются после коммита — ошибка отправки не откатывает оплату. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProNotifications {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final TelegramService telegramService;

    public void sendActivated(Long telegramId, User.Language lang, Subscription.PlanType plan,
                              LocalDateTime endDate, int bonusPoints, boolean renewal) {
        String title = ProPlans.title(plan, lang);
        String until = endDate.format(DATE);
        String msg = switch (lang == null ? User.Language.RU : lang) {
            case RU -> "🎉 <b>Поздравляем!</b>\n\n"
                    + (renewal ? "Ваша подписка WORK KG PRO успешно продлена.\n" : "Ваша подписка WORK KG PRO успешно активирована.\n")
                    + "📦 Тариф: <b>" + title + "</b>\n"
                    + "📅 Действует до: <b>" + until + "</b>\n"
                    + (bonusPoints > 0 ? "\n🎁 Вам начислен бонус: <b>" + fmt(bonusPoints) + " баллов</b>.\nВаш баланс бонусов обновлён." : "");
            case KY -> "🎉 <b>Куттуктайбыз!</b>\n\n"
                    + (renewal ? "WORK KG PRO жазылууңуз узартылды.\n" : "WORK KG PRO жазылууңуз активдештирилди.\n")
                    + "📦 Тариф: <b>" + title + "</b>\n"
                    + "📅 Аяктаган күнү: <b>" + until + "</b>\n"
                    + (bonusPoints > 0 ? "\n🎁 Сизге бонус: <b>" + fmt(bonusPoints) + " упай</b>.\nБонус балансыңыз жаңыланды." : "");
            case EN -> "🎉 <b>Congratulations!</b>\n\n"
                    + (renewal ? "Your WORK KG PRO subscription has been extended.\n" : "Your WORK KG PRO subscription is active.\n")
                    + "📦 Plan: <b>" + title + "</b>\n"
                    + "📅 Valid until: <b>" + until + "</b>\n"
                    + (bonusPoints > 0 ? "\n🎁 Bonus credited: <b>" + fmt(bonusPoints) + " points</b>.\nYour bonus balance is updated." : "");
        };
        send(telegramId, msg);
    }

    public void sendExpired(Long telegramId, User.Language lang) {
        String msg = switch (lang == null ? User.Language.RU : lang) {
            case RU -> "⏳ <b>Подписка WORK KG PRO закончилась.</b>\n\nВы перешли на бесплатный тариф. "
                    + "Продлите PRO в приложении, чтобы снова пользоваться всеми возможностями.";
            case KY -> "⏳ <b>WORK KG PRO жазылуусу бүттү.</b>\n\nСиз акысыз тарифке өттүңүз. "
                    + "Бардык мүмкүнчүлүктөр үчүн PRO'ну тиркемеде узартыңыз.";
            case EN -> "⏳ <b>Your WORK KG PRO subscription has ended.</b>\n\nYou are on the free plan now. "
                    + "Renew PRO in the app to get all features back.";
        };
        send(telegramId, msg);
    }

    private void send(Long telegramId, String msg) {
        try {
            telegramService.sendMessage(telegramId, msg);
        } catch (Exception e) {
            log.error("PRO notification failed for {}: {}", telegramId, e.getMessage());
        }
    }

    static String fmt(int n) {
        return String.format(java.util.Locale.US, "%,d", n).replace(',', ' ');
    }
}
