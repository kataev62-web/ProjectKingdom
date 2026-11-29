package ru.projectkingdom.state;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Государства, законы и обязательства: сохранение, восстановление и
 * атомарность операций.
 */
class KingdomStateDataTest {

    private static KingdomStateData fresh() { return new KingdomStateData(); }

    @Test void stateIsCreatedWithRulerAndCapital() {
        var data = fresh();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        UUID capital = UUID.randomUUID();
        assertTrue(data.createState(state, "Север", capital, ruler, "лев", 100L));
        var found = data.stateById(state);
        assertNotNull(found);
        assertEquals("Север", found.name());
        assertEquals(ruler, found.ruler());
        assertEquals(capital, found.capitalTown());
        assertEquals("лев", found.coatOfArms());
        assertEquals(1, data.states().size());
    }

    @Test void namesAreUniqueAndBounded() {
        var data = fresh();
        UUID first = UUID.randomUUID();
        assertTrue(data.createState(first, "Север", null, UUID.randomUUID(), "", 1L));
        assertFalse(data.createState(UUID.randomUUID(), "север", null, UUID.randomUUID(), "", 1L),
                "название не должно повторяться");
        assertFalse(data.createState(UUID.randomUUID(), "", null, UUID.randomUUID(), "", 1L));
        assertFalse(data.createState(UUID.randomUUID(), "x".repeat(49), null, UUID.randomUUID(), "", 1L));
        assertEquals(1, data.states().size());
    }

    @Test void powerIsTransferredOnlyToACitizen() {
        var data = fresh();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        data.createState(state, "Север", null, ruler, "", 1L);
        assertFalse(data.transferPower(state, stranger), "не гражданин не может принять власть");
        data.grantCitizenship(state, stranger, 2L);
        assertTrue(data.transferPower(state, stranger));
        assertEquals(stranger, data.stateById(state).ruler());
        assertFalse(data.transferPower(state, stranger), "повторная передача бессмысленна");
    }

    @Test void officesHoldOnePersonAndAreRevokedImmediately() {
        var data = fresh();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        UUID minister = UUID.randomUUID();
        data.createState(state, "Север", null, ruler, "", 1L);
        data.grantCitizenship(state, minister, 2L);
        assertTrue(data.appointOffice(state, KingdomStateData.Office.MINISTER_OF_LAW, minister, 3L));
        assertEquals(minister, data.office(state, KingdomStateData.Office.MINISTER_OF_LAW).holder());
        assertTrue(data.dismissOffice(state, KingdomStateData.Office.MINISTER_OF_LAW));
        assertNull(data.office(state, KingdomStateData.Office.MINISTER_OF_LAW),
                "после увольнения полномочия должны исчезнуть сразу");
        assertFalse(data.dismissOffice(state, KingdomStateData.Office.MINISTER_OF_LAW));
    }

    @Test void revocationOfCitizenshipRemovesTheOffices() {
        var data = fresh();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID();
        UUID minister = UUID.randomUUID();
        data.createState(state, "Север", null, ruler, "", 1L);
        data.grantCitizenship(state, minister, 2L);
        data.appointOffice(state, KingdomStateData.Office.TREASURER, minister, 3L);
        assertTrue(data.revokeCitizenship(state, minister));
        assertNull(data.office(state, KingdomStateData.Office.TREASURER));
        assertFalse(data.isCitizen(state, minister));
    }

    @Test void lawsAcceptOnlyKnownValues() {
        var data = fresh();
        UUID state = UUID.randomUUID();
        data.createState(state, "Север", null, UUID.randomUUID(), "", 1L);
        assertTrue(data.setLaw(state, KingdomStateLaws.Law.LAND_USE, "RESTRICTED", 5L));
        assertEquals("RESTRICTED", data.lawValue(state, KingdomStateLaws.Law.LAND_USE));
        assertFalse(data.setLaw(state, KingdomStateLaws.Law.LAND_USE, "SOMETHING", 6L));
        assertFalse(data.setLaw(state, KingdomStateLaws.Law.TAXATION, "5000", 7L));
        assertTrue(data.setLaw(state, KingdomStateLaws.Law.TAXATION, "250", 8L));
        assertEquals("250", data.lawValue(state, KingdomStateLaws.Law.TAXATION));
        assertEquals(KingdomStateLaws.Law.TRADE.fallback(),
                data.lawValue(state, KingdomStateLaws.Law.TRADE), "незаданный закон берёт значение по умолчанию");
    }

    @Test void relationsAreSymmetric() {
        var data = fresh();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        data.createState(a, "А", null, UUID.randomUUID(), "", 1L);
        data.createState(b, "Б", null, UUID.randomUUID(), "", 1L);
        assertTrue(data.setRelation(a, b, KingdomStateData.Relation.WAR, 3L));
        assertEquals(KingdomStateData.Relation.WAR, data.relationKind(a, b));
        assertEquals(KingdomStateData.Relation.WAR, data.relationKind(b, a));
        assertEquals(KingdomStateData.Relation.NEUTRAL, data.relationKind(a, a));
    }

    @Test void bordersNeverOverlap() {
        var data = fresh();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        data.createState(first, "А", null, UUID.randomUUID(), "", 1L);
        data.createState(second, "Б", null, UUID.randomUUID(), "", 1L);
        assertTrue(data.claimBorder("minecraft:overworld", 4, 7, first));
        assertFalse(data.claimBorder("minecraft:overworld", 4, 7, second),
                "чужой чанк не перехватывается");
        assertEquals(first, data.borderOwner("minecraft:overworld", 4, 7));
        assertTrue(data.claimBorder("minecraft:overworld", 4, 7, first), "повторное заявление безопасно");
        assertTrue(data.releaseBorder("minecraft:overworld", 4, 7, second) == false);
        assertTrue(data.releaseBorder("minecraft:overworld", 4, 7, first));
        assertNull(data.borderOwner("minecraft:overworld", 4, 7));
    }

    @Test void obligationsCarryNoMoneyAndCloseOnce() {
        var data = fresh();
        UUID state = UUID.randomUUID();
        UUID debtor = UUID.randomUUID();
        data.createState(state, "Север", null, UUID.randomUUID(), "", 1L);
        UUID id = UUID.randomUUID();
        assertTrue(data.createObligation(id, state, KingdomStateData.ObligationKind.TRIBUTE,
                debtor, null, 500L, 1000L, KingdomStateData.Delivery.CARAVAN, 1L));
        assertFalse(data.createObligation(id, state, KingdomStateData.ObligationKind.TRIBUTE,
                debtor, null, 500L, 1000L, KingdomStateData.Delivery.CARAVAN, 1L),
                "один и тот же идентификатор не дублируется");
        assertFalse(data.createObligation(UUID.randomUUID(), state,
                KingdomStateData.ObligationKind.TRIBUTE, debtor, null, 0L, 1000L,
                KingdomStateData.Delivery.CARAVAN, 1L), "нулевая сумма бессмысленна");
        assertTrue(data.closeObligation(id, KingdomStateData.ObligationStatus.PAID));
        assertFalse(data.closeObligation(id, KingdomStateData.ObligationStatus.PAID),
                "закрытое обязательство не закрывается повторно");
        assertEquals(1, data.obligations(state, null).size());
    }

    @Test void everythingSurvivesSaveAndRestore() {
        var data = fresh();
        UUID state = UUID.randomUUID();
        UUID ruler = UUID.randomUUID(), capital = UUID.randomUUID(), citizen = UUID.randomUUID();
        data.createState(state, "Север", capital, ruler, "щит", 10L);
        data.grantCitizenship(state, citizen, 11L);
        data.appointOffice(state, KingdomStateData.Office.CHANCELLOR, citizen, 12L);
        data.setLaw(state, KingdomStateLaws.Law.CITIZENSHIP, "BY_OFFICE", 13L);
        data.claimBorder("minecraft:overworld", 1, 2, state);
        UUID other = UUID.randomUUID();
        data.createState(other, "Юг", null, UUID.randomUUID(), "", 14L);
        data.setRelation(state, other, KingdomStateData.Relation.ALLY, 15L);
        data.createObligation(UUID.randomUUID(), state, KingdomStateData.ObligationKind.TAX,
                citizen, null, 250L, 999L, KingdomStateData.Delivery.ROYAL_COLLECTOR, 16L);

        CompoundTag tag = data.save(new CompoundTag());
        var restored = KingdomStateData.load(tag);

        assertEquals(2, restored.states().size());
        var restoredState = restored.stateById(state);
        assertNotNull(restoredState);
        assertEquals("Север", restoredState.name());
        assertEquals("щит", restoredState.coatOfArms());
        assertEquals(capital, restoredState.capitalTown());
        assertEquals(ruler, restoredState.ruler());
        assertTrue(restored.isCitizen(state, citizen));
        assertEquals(citizen, restored.office(state, KingdomStateData.Office.CHANCELLOR).holder());
        assertEquals("BY_OFFICE", restored.lawValue(state, KingdomStateLaws.Law.CITIZENSHIP));
        assertEquals(state, restored.borderOwner("minecraft:overworld", 1, 2));
        assertEquals(KingdomStateData.Relation.ALLY, restored.relationKind(state, other));
        assertEquals(1, restored.obligations(state, null).size());
        assertEquals(KingdomStateData.Delivery.ROYAL_COLLECTOR,
                restored.obligations(state, null).get(0).delivery());
    }
}
