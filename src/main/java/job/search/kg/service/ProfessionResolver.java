package job.search.kg.service;

import job.search.kg.entity.Category;
import job.search.kg.entity.Subcategory;
import job.search.kg.exceptions.ResourceNotFoundException;
import job.search.kg.repo.SubcategoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Профессия для вакансии и резюме. Она обязательна в базе, но в новой категории её может ещё не быть,
 * а человек мог её не выбрать — тогда ставим «Другое» этой категории, а не отвечаем ошибкой.
 */
@Component
@RequiredArgsConstructor
public class ProfessionResolver {

    public static final String OTHER_RU = "Другое";

    private final SubcategoryRepository subcategoryRepository;

    public Subcategory resolve(Category category, Integer subcategoryId) {
        if (subcategoryId != null && subcategoryId > 0) {
            return subcategoryRepository.findById(subcategoryId)
                    .orElseThrow(() -> new ResourceNotFoundException("Профессия не найдена — выберите другую"));
        }
        return other(category);
    }

    public Subcategory other(Category category) {
        return subcategoryRepository.findFirstByCategoryIdAndNameRuIgnoreCaseOrderByIdAsc(category.getId(), OTHER_RU)
                .orElseGet(() -> {
                    Subcategory s = new Subcategory();
                    s.setCategory(category);
                    s.setNameRu(OTHER_RU);
                    s.setNameKy("Башка");
                    s.setNameEn("Other");
                    s.setIsActive(true);
                    return subcategoryRepository.save(s);
                });
    }
}
