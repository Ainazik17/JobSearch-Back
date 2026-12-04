package job.search.kg.service.moderation;

import job.search.kg.entity.User;
import job.search.kg.service.ops.OperatorPeopleService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;

/**
 * Проверки владельца при действиях в приложении: заблокированный модератором не публикует,
 * а объявление, отправленное на исправление, после включения уходит на повторную проверку.
 */
@Component
@RequiredArgsConstructor
public class OwnerGuard {

    private final OperatorPeopleService people;

    public static void requireNotBanned(User u) {
        if (u != null && Boolean.TRUE.equals(u.getIsBanned())) {
            String until = u.getBannedUntil() == null ? "" : " до " + u.getBannedUntil().format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"));
            throw new AccessDeniedException("Аккаунт заблокирован модератором" + until + ". Напишите в поддержку WORK KG");
        }
    }

    public static IllegalArgumentException blocked(String noun) {
        return new IllegalArgumentException(capitalize(noun) + " заблокирована модератором. Напишите в поддержку WORK KG");
    }

    /** Владелец включил объявление после «на исправление» — сообщаем, что оно на проверке.
     *  @param what «Вакансия «Повар» отправлена» / «Задание «…» отправлено» */
    public void resubmitted(User owner, String what) {
        people.messageOwner(owner, "🕵️ " + what + " на проверку модератору. Опубликуем, как только проверим.");
    }

    private static String capitalize(String s) {
        return s == null || s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
