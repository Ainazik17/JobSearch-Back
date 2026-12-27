package job.search.kg.dto.request.admin;

import lombok.Data;

@Data
public class CreateCategoryRequest {
    /** Сфера, в которой показывать категорию (для самой сферы не нужен) */
    private Integer sphereId;
    private String nameRu;
    private String nameKy;
    private String nameEn;
    private String icon; // emoji
    private Boolean isActive;
}
