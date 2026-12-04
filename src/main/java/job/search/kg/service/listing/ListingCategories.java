package job.search.kg.service.listing;

import job.search.kg.entity.Gig;
import job.search.kg.entity.WorkerOffer;

import java.util.EnumMap;
import java.util.Map;

/** Названия категорий из ТЗ (п. 6–7) — одни для админки, приложения и бота */
public final class ListingCategories {

    private ListingCategories() {
    }

    public static final Map<Gig.Category, String> GIG = new EnumMap<>(Map.ofEntries(
            Map.entry(Gig.Category.LOADERS, "Грузчики и разнорабочие"),
            Map.entry(Gig.Category.CONSTRUCTION, "Строительство"),
            Map.entry(Gig.Category.CLEANING, "Уборка"),
            Map.entry(Gig.Category.COURIER, "Курьерская доставка"),
            Map.entry(Gig.Category.REPAIR, "Ремонт и монтаж"),
            Map.entry(Gig.Category.HOUSEHOLD, "Помощь по хозяйству"),
            Map.entry(Gig.Category.PROMO, "Промоутеры"),
            Map.entry(Gig.Category.EVENTS, "Мероприятия"),
            Map.entry(Gig.Category.AGRO, "Сельское хозяйство"),
            Map.entry(Gig.Category.DRIVERS, "Водители"),
            Map.entry(Gig.Category.ONLINE, "Онлайн-задания"),
            Map.entry(Gig.Category.OTHER, "Другие задания")));

    public static final Map<WorkerOffer.Category, String> SERVICE = new EnumMap<>(Map.ofEntries(
            Map.entry(WorkerOffer.Category.ELECTRIC, "Электрики"),
            Map.entry(WorkerOffer.Category.PLUMBING, "Сантехники"),
            Map.entry(WorkerOffer.Category.BUILDING, "Строители"),
            Map.entry(WorkerOffer.Category.PAINTING, "Малярные работы"),
            Map.entry(WorkerOffer.Category.INSULATION, "Утепление домов"),
            Map.entry(WorkerOffer.Category.FACADE, "Фасадные работы"),
            Map.entry(WorkerOffer.Category.RENOVATION, "Ремонт"),
            Map.entry(WorkerOffer.Category.AUTO, "Автомеханики"),
            Map.entry(WorkerOffer.Category.FURNITURE, "Мебельщики"),
            Map.entry(WorkerOffer.Category.MOVING, "Перевозки"),
            Map.entry(WorkerOffer.Category.CLEANING, "Клининговые услуги"),
            Map.entry(WorkerOffer.Category.TUTORING, "Репетиторы"),
            Map.entry(WorkerOffer.Category.COMPUTER, "Компьютерные услуги"),
            Map.entry(WorkerOffer.Category.PHOTO_VIDEO, "Фото и видеосъёмка"),
            Map.entry(WorkerOffer.Category.BEAUTY, "Красота и уход"),
            Map.entry(WorkerOffer.Category.OTHER, "Другие услуги")));

    public static String title(Gig.Category c) {
        return c == null ? null : GIG.get(c);
    }

    public static String title(WorkerOffer.Category c) {
        return c == null ? null : SERVICE.get(c);
    }
}
