package job.search.kg.service.user;

import job.search.kg.repo.CompanyRepository;
import job.search.kg.service.MinioStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/** Логотипы компаний для карточек вакансий: список держим в памяти минуту, чтобы не ходить в базу за каждой карточкой */
@Component
@RequiredArgsConstructor
public class CompanyLogos {

    private static final long TTL_MS = 60_000;

    private record Snapshot(Map<Long, String> byUser, long at) {}

    private final CompanyRepository companyRepository;
    private final MinioStorageService storage;
    private volatile Snapshot cache;

    /** Ссылка на логотип компании этого владельца; null — нет логотипа */
    public String forOwner(Long userId) {
        Snapshot s = cache;
        if (s == null || System.currentTimeMillis() - s.at() > TTL_MS) {
            Map<Long, String> m = new HashMap<>();
            for (Object[] r : companyRepository.findLogos()) m.put((Long) r[0], (String) r[1]);
            s = new Snapshot(m, System.currentTimeMillis());
            cache = s;
        }
        return resolve(s.byUser().get(userId));
    }

    public String resolve(String url) {
        if (url == null) return null;
        try {
            return storage.resolveUrl(url);
        } catch (Exception e) {
            return null;
        }
    }

    /** Логотип сменили — показать сразу */
    public void refresh() {
        cache = null;
    }
}
