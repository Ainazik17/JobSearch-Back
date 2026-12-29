package job.search.kg.service.user;

import java.util.Locale;

/** Поиск по словам: каждое слово запроса должно встретиться в одном из полей (регистр и «ё» не важны) */
final class SearchText {

    private SearchText() {}

    static boolean matches(String query, String... fields) {
        if (query == null || query.isBlank()) return true;
        StringBuilder text = new StringBuilder();
        for (String f : fields) if (f != null) text.append(normalize(f)).append('\n');
        for (String word : normalize(query).trim().split("\\s+")) {
            if (text.indexOf(word) < 0) return false;
        }
        return true;
    }

    private static String normalize(String s) {
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }
}
