package job.search.kg.service.ops;

import job.search.kg.dto.ops.OpsDtos.*;
import job.search.kg.entity.*;
import job.search.kg.exceptions.ConflictException;
import job.search.kg.repo.*;
import job.search.kg.service.listing.ListingMediaService;
import job.search.kg.service.staff.AuditService;
import job.search.kg.telegram.notification.GigNotificationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Этап 4: разовые задания и услуги от имени заказчиков и специалистов */
class OperatorListingsTest {

    private final GigRepository gigs = mock(GigRepository.class);
    private final WorkerOfferRepository offers = mock(WorkerOfferRepository.class);
    private final CityRepository cities = mock(CityRepository.class);
    private final DealRepository deals = mock(DealRepository.class);
    private final OperatorPeopleService people = mock(OperatorPeopleService.class);
    private final OperatorResumeService resumes = mock(OperatorResumeService.class);
    private final ListingMediaService media = mock(ListingMediaService.class);
    private final AuditService audit = mock(AuditService.class);
    private final GigNotificationService gigNotifications = mock(GigNotificationService.class);

    private final job.search.kg.service.listing.ListingCategories categories = mock(job.search.kg.service.listing.ListingCategories.class);

    private final OperatorGigService gigService = new OperatorGigService(gigs, cities, mock(AdminAuditRepository.class), people,
            resumes, media, audit, gigNotifications, categories);
    private final OperatorServiceOfferService offerService = new OperatorServiceOfferService(offers, cities, deals,
            mock(AdminAuditRepository.class), people, resumes, media, audit, categories);

    private final Admin operator = Admin.builder().id(10L).email("op@x.kg").role(Admin.AdminRole.OPERATOR).isActive(true).build();
    private final Admin senior = Admin.builder().id(11L).email("s@x.kg").role(Admin.AdminRole.SENIOR_OPERATOR).isActive(true).build();
    private User owner;
    private final LocalDate tomorrow = LocalDate.now(ZoneId.of("Asia/Bishkek")).plusDays(1);

    @BeforeEach
    void setUp() {
        owner = new User();
        owner.setId(5L);
        owner.setTelegramId(555L);
        owner.setFirstName("Азамат");
        owner.setPhone("+996700000001");
        when(people.ownerOf(any(), any(), any())).thenReturn(owner);
        City city = new City();
        city.setId(1);
        city.setNameRu("Бишкек");
        when(cities.findById(1)).thenReturn(Optional.of(city));
        when(gigs.save(any())).thenAnswer(i -> {
            Gig g = i.getArgument(0);
            if (g.getId() == null) g.setId(80L);
            return g;
        });
        when(offers.save(any())).thenAnswer(i -> {
            WorkerOffer o = i.getArgument(0);
            if (o.getId() == null) o.setId(90L);
            return o;
        });
        when(categories.require(any(), any(), any())).thenAnswer(i -> i.getArgument(1));
        when(categories.title(ListingPhoto.Kind.GIG, "LOADERS")).thenReturn("Грузчики и разнорабочие");
        when(categories.title(ListingPhoto.Kind.SERVICE, "ELECTRIC")).thenReturn("Электрики");
        when(media.contactCounts(any(), any())).thenReturn(Map.of());
        when(deals.workerStats(any())).thenReturn(List.of());
        when(deals.findForWorker(any())).thenReturn(List.of());
    }

    private GigRequest gigReq(String consent, LocalDate date) {
        return new GigRequest(null, new Owner(5L, null, null), "Нужны 2 грузчика на переезд", "LOADERS",
                "3 этаж без лифта", 1, "Свердловский", "ул. Ленина 1", date, "10:00", 2, 1500, Gig.PayUnit.TOTAL,
                false, null, "Физически крепкие", consent, consent != null);
    }

    private ServiceRequest offerReq(String consent, Integer price) {
        return new ServiceRequest(null, new Owner(5L, null, null), "Электрик: проводка и розетки", "ELECTRIC",
                "Выезд в день обращения", "Азамат-электрик", 1, "Восток-5", null, price, WorkerOffer.PriceUnit.VISIT,
                "8 лет", List.of("Сб", "Пн", "Xx"), "с 9 до 19", null, consent, consent != null);
    }

    // ---------- Разовые задания ----------

    @Test
    void gigNeedsConsent() {
        assertThrows(IllegalArgumentException.class, () -> gigService.create(gigReq(null, tomorrow), operator));
        verify(gigs, never()).save(any());
    }

    @Test
    void gigCreatedAsNewAndHiddenFromFeed() {
        var v = gigService.create(gigReq("CALL", tomorrow), operator);
        assertEquals(Gig.Status.NEW, v.row().status());
        assertFalse(v.row().visible());
        assertEquals("Грузчики и разнорабочие", v.row().categoryTitle());
        assertEquals("Свердловский, ул. Ленина 1", v.address());
        assertEquals("2", v.peopleCount());
        assertEquals("+996700000001", v.phone()); // номер заказчика по умолчанию
        verify(audit).log(eq(operator), eq("GIG_CREATE"), eq("GIG"), eq(80L), anyString());
    }

    @Test
    void gigPastDateRejected() {
        LocalDate yesterday = tomorrow.minusDays(2);
        assertThrows(IllegalArgumentException.class, () -> gigService.create(gigReq("CALL", yesterday), operator));
    }

    @Test
    void operatorPublishGoesToReviewSeniorApprovesAndWorkersNotified() {
        Gig g = gigOf(Gig.Status.NEW);
        var v = gigService.status(80L, new StatusAction("PUBLISH", null), operator);
        assertEquals(Gig.Status.PENDING_REVIEW, v.row().status());
        assertFalse(g.getIsActive());

        assertThrows(AccessDeniedException.class, () -> gigService.status(80L, new StatusAction("APPROVE", null), operator));
        v = gigService.status(80L, new StatusAction("APPROVE", null), senior);
        assertEquals(Gig.Status.ACTIVE, v.row().status());
        assertTrue(g.getIsActive());
    }

    @Test
    void publishWithResponsesBecomesHasResponses() {
        gigOf(Gig.Status.ARCHIVED);
        when(media.contactCounts(eq(ListingPhoto.Kind.GIG), any())).thenReturn(Map.of(80L, 3L));
        var v = gigService.status(80L, new StatusAction("PUBLISH", null), senior);
        assertEquals(Gig.Status.HAS_RESPONSES, v.row().status());
        assertTrue(v.row().visible());
    }

    @Test
    void executorChosenRemovesFromFeed() {
        Gig g = gigOf(Gig.Status.HAS_RESPONSES);
        g.setIsActive(true);
        gigService.status(80L, new StatusAction("EXECUTOR_CHOSEN", null), operator);
        assertFalse(g.getIsActive());
        gigService.status(80L, new StatusAction("DONE", null), operator);
        assertEquals(Gig.Status.DONE, g.getStatus());
    }

    @Test
    void cannotPublishPastGig() {
        Gig g = gigOf(Gig.Status.ARCHIVED);
        g.setWorkDate(tomorrow.minusDays(3));
        assertThrows(ConflictException.class, () -> gigService.status(80L, new StatusAction("PUBLISH", null), senior));
    }

    @Test
    void blockOnlyBySeniorWithReasonAndLocksOtherActions() {
        Gig g = gigOf(Gig.Status.ACTIVE);
        assertThrows(AccessDeniedException.class, () -> gigService.status(80L, new StatusAction("BLOCK", "спам"), operator));
        assertThrows(IllegalArgumentException.class, () -> gigService.status(80L, new StatusAction("BLOCK", " "), senior));
        gigService.status(80L, new StatusAction("BLOCK", "мошенничество"), senior);
        assertEquals(Gig.Status.BLOCKED, g.getStatus());
        assertFalse(g.getIsActive());
        assertThrows(ConflictException.class, () -> gigService.status(80L, new StatusAction("PUBLISH", null), senior));
        gigService.status(80L, new StatusAction("UNBLOCK", null), senior);
        assertEquals(Gig.Status.NEW, g.getStatus());
    }

    @Test
    void onlySeniorDeletesGigTogetherWithPhotosAndResponses() {
        Gig g = gigOf(Gig.Status.ARCHIVED);
        assertThrows(AccessDeniedException.class, () -> gigService.delete(80L, operator));
        verify(gigs, never()).delete(any(Gig.class));
        gigService.delete(80L, senior);
        verify(media).purge(ListingPhoto.Kind.GIG, 80L);
        verify(gigs).delete(g);
        verify(audit).log(eq(senior), eq("GIG_DELETE"), eq("GIG"), eq(80L), anyString());
    }

    private Gig gigOf(Gig.Status status) {
        Gig g = new Gig();
        g.setId(80L);
        g.setUser(owner);
        g.setTitle("Грузчики");
        g.setWorkDate(tomorrow);
        g.setPay(1000);
        g.setStatus(status);
        g.setIsActive(status.visible());
        g.setCreatedByAdminId(10L);
        when(gigs.findById(80L)).thenReturn(Optional.of(g));
        return g;
    }

    // ---------- Услуги ----------

    @Test
    void serviceCreatedAsDraftWithNegotiablePriceAndSortedDays() {
        when(offers.findByUser(owner)).thenReturn(Optional.empty());
        var v = offerService.create(offerReq("IN_PERSON", null), operator);
        assertEquals(WorkerOffer.Status.DRAFT, v.row().status());
        assertFalse(v.row().visible());
        assertEquals("Договорная", v.row().price());
        assertEquals("Электрики", v.row().categoryTitle());
        assertEquals("Азамат-электрик", v.row().displayName());
        assertEquals(List.of("Пн", "Сб"), v.days());
        assertEquals(List.of("Электрик: проводка и розетки"), v.skills()); // навыки по умолчанию — название
    }

    @Test
    void oneServiceCardPerPerson() {
        WorkerOffer existing = new WorkerOffer();
        existing.setId(7L);
        when(offers.findByUser(owner)).thenReturn(Optional.of(existing));
        ConflictException e = assertThrows(ConflictException.class, () -> offerService.create(offerReq("CALL", 1000), operator));
        assertTrue(e.getMessage().contains("№7"));
    }

    @Test
    void serviceNeedsDays() {
        when(offers.findByUser(owner)).thenReturn(Optional.empty());
        var r = new ServiceRequest(null, new Owner(5L, null, null), "Сантехник", "PLUMBING", null, null, 1,
                null, null, 500, null, null, List.of(), null, null, "CALL", true);
        assertThrows(IllegalArgumentException.class, () -> offerService.create(r, operator));
    }

    @Test
    void servicePublishFlowAndBlock() {
        WorkerOffer o = new WorkerOffer();
        o.setId(90L);
        o.setUser(owner);
        o.setTitle("Электрик");
        o.setSkills("Электрик");
        o.setStatus(WorkerOffer.Status.DRAFT);
        o.setIsActive(false);
        when(offers.findById(90L)).thenReturn(Optional.of(o));

        assertEquals(WorkerOffer.Status.PENDING_REVIEW, offerService.status(90L, new StatusAction("SUBMIT", null), operator).row().status());
        assertEquals(WorkerOffer.Status.PUBLISHED, offerService.status(90L, new StatusAction("APPROVE", null), senior).row().status());
        assertTrue(o.getIsActive());
        offerService.status(90L, new StatusAction("BLOCK", "фейковые фото"), senior);
        assertFalse(o.getIsActive());
        assertEquals("фейковые фото", o.getStatusComment());
        assertThrows(ConflictException.class, () -> offerService.status(90L, new StatusAction("PUBLISH", null), senior));
    }

    @Test
    void ratingFromConfirmedDeals() {
        WorkerOffer o = new WorkerOffer();
        o.setId(90L);
        o.setUser(owner);
        o.setSkills("Электрик");
        o.setPrice(800);
        o.setPriceUnit(WorkerOffer.PriceUnit.HOUR);
        o.setStatus(WorkerOffer.Status.PUBLISHED);
        when(offers.findById(90L)).thenReturn(Optional.of(o));
        when(deals.workerStats(any())).thenReturn(List.<Object[]>of(new Object[]{5L, 4.666, 3L}));
        var v = offerService.get(90L);
        assertEquals(4.7, v.row().rating());
        assertEquals(3, v.row().reviews());
        assertEquals("800 сом / час", v.row().price());
        assertEquals("Электрик", v.row().title()); // старая карточка без названия — по навыкам
    }
}
