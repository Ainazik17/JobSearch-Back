package job.search.kg.service.support;

import job.search.kg.entity.SupportTicket;
import job.search.kg.telegram.TelegramService;
import job.search.kg.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Уведомления техподдержки в Telegram (после коммита транзакции):
 * пользователю — принято / взято в работу / ответ / решено;
 * операторам — новое обращение и новые сообщения (если задан чат support.operators-chat-id).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SupportNotifier {

    private final TelegramService telegram;

    @Value("${support.operators-chat-id:}")
    private String operatorsChatId = "";

    public void ticketCreated(SupportTicket t) {
        toUser(t, "✅ <b>Обращение №" + t.getId() + " принято</b>\n\n" +
                "Категория: " + SupportService.title(t.getCategory()) + "\n" +
                "Ответим в течение 30 минут в рабочее время. Ответ придёт сюда и в разделе «Техподдержка».");
        toOperators("🆕 Обращение №" + t.getId() + " · " + SupportService.title(t.getCategory()) + "\n" +
                name(t) + "\n\n" + esc(SupportService.preview(t.getDescription())));
    }

    public void takenInWork(SupportTicket t) {
        toUser(t, "🔵 Оператор начал работу над обращением №" + t.getId() + ".");
    }

    public void operatorReplied(SupportTicket t) {
        toUser(t, "💬 <b>Ответ по обращению №" + t.getId() + "</b>\n\nОткройте «Техподдержка» в WORK KG, чтобы прочитать и ответить.");
    }

    public void resolved(SupportTicket t) {
        toUser(t, "🟢 <b>Обращение №" + t.getId() + " решено</b>\n\n" +
                "Оцените, пожалуйста, работу поддержки в разделе «Техподдержка». Если проблема осталась — откройте обращение повторно.");
    }

    public void rejected(SupportTicket t) {
        toUser(t, "🔴 Обращение №" + t.getId() + " закрыто без решения. Подробности — в разделе «Техподдержка».");
    }

    public void userReplied(SupportTicket t) {
        toOperators("✉️ Новое сообщение в обращении №" + t.getId() + " · " + name(t));
    }

    public void ticketReopened(SupportTicket t) {
        toOperators("🔁 Обращение №" + t.getId() + " открыто повторно · " + name(t));
    }

    private void toUser(SupportTicket t, String text) {
        Long tg = t.getUser().getTelegramId();
        AfterCommit.run(() -> {
            try {
                telegram.sendMessage(tg, text);
            } catch (Exception e) {
                log.warn("Support notify user {} failed: {}", tg, e.getMessage());
            }
        });
    }

    private void toOperators(String text) {
        if (operatorsChatId == null || operatorsChatId.isBlank()) return;
        long chat;
        try {
            chat = Long.parseLong(operatorsChatId.trim());
        } catch (NumberFormatException e) {
            return;
        }
        AfterCommit.run(() -> {
            try {
                telegram.sendMessage(chat, text);
            } catch (Exception e) {
                log.warn("Support notify operators failed: {}", e.getMessage());
            }
        });
    }

    private static String name(SupportTicket t) {
        String n = t.getUserName() != null ? t.getUserName() : "Пользователь";
        return esc(n + (t.getUserUsername() != null ? " @" + t.getUserUsername() : ""));
    }

    /** Текст пользователя в HTML-сообщении Telegram */
    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
