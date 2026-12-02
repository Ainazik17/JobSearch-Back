package job.search.kg.service.pro;

import job.search.kg.entity.Subscription.PlanType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class ProPlansTest {

    @Test
    void tariffGridMatchesSpec() {
        assertEquals(599, ProPlans.forSale(PlanType.ONE_MONTH).price());
        assertEquals(30, ProPlans.forSale(PlanType.ONE_MONTH).days());
        assertEquals(500, ProPlans.forSale(PlanType.ONE_MONTH).bonusPoints());

        assertEquals(990, ProPlans.forSale(PlanType.THREE_MONTHS).price());
        assertEquals(90, ProPlans.forSale(PlanType.THREE_MONTHS).days());
        assertEquals(1500, ProPlans.forSale(PlanType.THREE_MONTHS).bonusPoints());
        assertEquals("Популярный", ProPlans.forSale(PlanType.THREE_MONTHS).badge());

        assertEquals(1790, ProPlans.forSale(PlanType.SIX_MONTHS).price());
        assertEquals(180, ProPlans.forSale(PlanType.SIX_MONTHS).days());
        assertEquals(3000, ProPlans.forSale(PlanType.SIX_MONTHS).bonusPoints());
        assertEquals("Максимальная выгода", ProPlans.forSale(PlanType.SIX_MONTHS).badge());
    }

    @Test
    void legacyPlansAreNotForSale() {
        assertThrows(IllegalArgumentException.class, () -> ProPlans.forSale(PlanType.ONE_WEEK));
        assertThrows(IllegalArgumentException.class, () -> ProPlans.forSale(PlanType.THREE_DAYS));
        assertEquals(0, ProPlans.bonusPoints(PlanType.ONE_WEEK));
        assertEquals(7, ProPlans.days(PlanType.ONE_WEEK));
    }

    @Test
    void referralIsTenPercentInPointsAtTenPerSom() {
        assertEquals(599, ProPlans.referralPoints(new BigDecimal("599")));
        assertEquals(990, ProPlans.referralPoints(new BigDecimal("990.00")));
        assertEquals(1790, ProPlans.referralPoints(new BigDecimal("1790")));
        assertEquals(59, ProPlans.referralPoints(new BigDecimal("59.99"))); // вниз до целого
        assertEquals(0, ProPlans.referralPoints(null));
    }
}
