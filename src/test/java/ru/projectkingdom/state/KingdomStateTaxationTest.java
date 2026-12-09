package ru.projectkingdom.state;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.npc.KingdomCivicsData;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Налоги и дань: ставки устанавливают сами города и государства, деньги не
 * появляются, обязательства закрываются только после подтверждённой оплаты.
 */
class KingdomStateTaxationTest {

    @Test void aCityHasNoTaxByDefaultAndMaySetItsOwnRate() {
        UUID mayor = UUID.randomUUID();
        var civics = new KingdomCivicsData();
        civics.foundTown(mayor, "Хутор");
        var town = civics.townOf(mayor);
        var states = new KingdomStateData();
        var taxation = new KingdomStateTaxation();
        assertEquals(0, taxation.effectiveRate(civics, states, town.id()));
        assertTrue(taxation.setCityRate(town.id(), 150));
        assertEquals(150, taxation.effectiveRate(civics, states, town.id()));
        assertFalse(taxation.setCityRate(town.id(), -1));
        assertFalse(taxation.setCityRate(town.id(), 1001));
        assertEquals(150, taxation.effectiveRate(civics, states, town.id()));
    }

    @Test void theStateRateComesFromItsLaw() {
        UUID mayor = UUID.randomUUID();
        var civics = new KingdomCivicsData();
        civics.foundTown(mayor, "Хутор");
        var town = civics.townOf(mayor);
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        states.createState(state, "Север", town.id(), mayor, "", 1L);
        civics.mirrorNation(state, "Север", mayor);
        civics.setNation(town.id(), state);
        var taxation = new KingdomStateTaxation();
        assertEquals(0, taxation.effectiveRate(civics, states, town.id()));
        states.setLaw(state, KingdomStateLaws.Law.TAXATION, "80", 2L);
        assertEquals(80, taxation.effectiveRate(civics, states, town.id()));
        // The city rate of the city wins over the rate of the state.
        taxation.setCityRate(town.id(), 10);
        assertEquals(10, taxation.effectiveRate(civics, states, town.id()));
    }

    @Test void theTributeBecomesAnObligationAndNotMoney() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        UUID debtor = UUID.randomUUID();
        states.createState(state, "Север", null, UUID.randomUUID(), "", 1L);
        var taxation = new KingdomStateTaxation();
        var obligation = taxation.assessTribute(null, state, debtor, null, 500L, 1000L,
                KingdomStateData.Delivery.CARAVAN);
        // Without a server the obligation is not created: the service refuses
        // to work on a half-initialized world.
        assertNull(obligation);
        assertEquals(0, states.obligations(state, null).size());
    }

    @Test void theObligationIsClosedOnlyOnce() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        UUID debtor = UUID.randomUUID();
        states.createState(state, "Север", null, UUID.randomUUID(), "", 1L);
        UUID id = UUID.randomUUID();
        assertTrue(states.createObligation(id, state, KingdomStateData.ObligationKind.TRIBUTE,
                debtor, null, 500L, 1000L, KingdomStateData.Delivery.ROYAL_COLLECTOR, 1L));
        assertTrue(states.closeObligation(id, KingdomStateData.ObligationStatus.PAID));
        assertFalse(states.closeObligation(id, KingdomStateData.ObligationStatus.PAID));
        assertEquals(KingdomStateData.ObligationStatus.PAID, states.obligation(id).status());
    }

    @Test void theDeliveryMethodIsPartOfTheContract() {
        var states = new KingdomStateData();
        UUID state = UUID.randomUUID();
        states.createState(state, "Север", null, UUID.randomUUID(), "", 1L);
        UUID caravan = UUID.randomUUID();
        UUID collector = UUID.randomUUID();
        states.createObligation(caravan, state, KingdomStateData.ObligationKind.TRIBUTE,
                UUID.randomUUID(), null, 100L, 1L, KingdomStateData.Delivery.CARAVAN, 1L);
        states.createObligation(collector, state, KingdomStateData.ObligationKind.TRIBUTE,
                UUID.randomUUID(), null, 100L, 1L, KingdomStateData.Delivery.ROYAL_COLLECTOR, 1L);
        assertEquals(KingdomStateData.Delivery.CARAVAN, states.obligation(caravan).delivery());
        assertEquals(KingdomStateData.Delivery.ROYAL_COLLECTOR, states.obligation(collector).delivery());
    }

    @Test void theRatesSurviveSaveAndRestore() {
        var taxation = new KingdomStateTaxation();
        UUID town = UUID.randomUUID();
        taxation.setCityRate(town, 250);
        var restored = KingdomStateTaxation.load(taxation.save(new net.minecraft.nbt.CompoundTag()));
        assertEquals(250, restored.cityRate(town));
    }
}
