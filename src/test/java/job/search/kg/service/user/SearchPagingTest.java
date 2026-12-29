package job.search.kg.service.user;

import job.search.kg.dto.request.user.SearchRequest;
import job.search.kg.service.user.BotSearchService.Found;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.*;

/** Выдача поиска: порядок объявлений, страницы, поиск по словам */
class SearchPagingTest {

    private static List<Long> ids(List<Found<Long>> found) {
        return found.stream().map(Found::item).toList();
    }

    private static List<Found<Long>> arrange(boolean subscription) {
        // 1 — поднято, 4 — поднято и бесплатно, 2 — бесплатно, 3 и 6 — свои, 5 — закрыто
        return BotSearchService.arrange(List.of(1L, 2L, 3L, 4L, 5L, 6L), subscription, Set.of(1L, 4L), i -> i,
                i -> i == 3L || i == 6L, i -> LocalDateTime.of(2026, 1, 1, 0, 0).plusDays(i), others -> Set.of(2L, 4L));
    }

    private static SearchRequest request(Integer page, Integer size) {
        SearchRequest r = new SearchRequest();
        r.setPage(page);
        r.setSize(size);
        return r;
    }

    @Test
    void withSubscriptionKeepsOrderAndOpensEverything() {
        var found = arrange(true);
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L), ids(found));
        assertTrue(found.stream().allMatch(Found::open));
        assertTrue(found.stream().noneMatch(Found::free));
    }

    @Test
    void withoutSubscriptionBoostedThenFreeThenOwnThenClosed() {
        var found = arrange(false);
        assertEquals(List.of(4L, 1L, 2L, 6L, 3L, 5L), ids(found));
        assertEquals(List.of(true, false, true, true, true, false), found.stream().map(Found::open).toList());
        assertEquals(List.of(true, false, true, false, false, false), found.stream().map(Found::free).toList());
        assertEquals(List.of(true, true, false, false, false, false), found.stream().map(Found::boosted).toList());
    }

    @Test
    void pagesCoverEverythingOnce() {
        List<Long> all = LongStream.range(0, 45).boxed().toList();
        List<Long> seen = new ArrayList<>();
        for (int p = 0; p < 3; p++) seen.addAll(BotSearchService.page(all, request(p, 20)));
        assertEquals(all, seen);
        assertEquals(List.of(), BotSearchService.page(all, request(3, 20)));
        assertEquals(List.of(), BotSearchService.page(all, request(Integer.MAX_VALUE, 50)));
    }

    @Test
    void oldAppWithoutSizeGetsEverythingAndSizeIsLimited() {
        List<Long> all = LongStream.range(0, 80).boxed().toList();
        assertEquals(80, BotSearchService.page(all, request(null, null)).size());
        assertEquals(50, BotSearchService.page(all, request(0, 1000)).size());
        assertEquals(1, BotSearchService.page(all, request(-5, 0)).size());
    }

    @Test
    void everyWordMustBeFoundInAnyField() {
        assertTrue(SearchText.matches("  ", "Повар"));
        assertTrue(SearchText.matches("повар dodo", "Пиццамейкер-Повар", "Dodo Pizza", null));
        assertTrue(SearchText.matches("самолет", "Курьер", "Ковёр Самолёт"));
        assertFalse(SearchText.matches("повар dodo", "Повар", "Хачапурная"));
    }
}
