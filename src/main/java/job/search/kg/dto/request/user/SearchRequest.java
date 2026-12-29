package job.search.kg.dto.request.user;

import lombok.Data;

@Data
public class SearchRequest {
    private Integer cityId;
    private Integer categoryId;
    private Integer subcategoryId;
    private Integer sphereId;
    /** Слова из строки поиска: должность, компания */
    private String query;
    /** Страница с нуля и её размер; без size — вся выдача */
    private Integer page;
    private Integer size;
}
