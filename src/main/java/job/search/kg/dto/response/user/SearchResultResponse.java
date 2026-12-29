package job.search.kg.dto.response.user;

import lombok.Data;

import java.util.List;

@Data
public class SearchResultResponse<T> {
    private List<T> results;
    /** Сколько всего нашлось, а не сколько на этой странице */
    private Integer total;
}