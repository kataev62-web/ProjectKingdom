package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * The building of an enterprise: its work slots and the rules of the hire.
 *
 * <p>The building hires the workers itself: the owner, the profession of the
 * slot and the free place are checked by the building, so a menu, a command
 * and a packet all obey the same rules.
 */
final class KingdomWorkplaceTest {

    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID ENTERPRISE = UUID.randomUUID();

    private static KingdomWorkplace.Building building(int slots) {
        var hired = new java.util.ArrayList<KingdomWorkplace.Hired>();
        for (int index = 0; index < slots; index++) {
            hired.add(new KingdomWorkplace.Hired(null, null));
        }
        return KingdomWorkplace.building(ENTERPRISE, "LUMBER", OWNER, 0, "lumberjack", hired);
    }

    @Test void theWorkerIsHiredIntoTheFreeSlotOfHisProfession() {
        UUID worker = UUID.randomUUID();
        var result = KingdomWorkplace.hire(building(1), worker, "Ana", OWNER, "lumberjack");
        assertTrue(result.ok(), "the worker is hired");
        assertNotNull(result.building(), "the new building is returned");
        assertEquals(worker, result.building().slotOf(worker).worker(), "the worker holds the slot");
        assertEquals("Ana", result.building().slotOf(worker).workerName(), "the real name is kept");
    }

    @Test void theBuildingRefusesTheWorkerOfAnotherEnterprise() {
        var result = KingdomWorkplace.hire(building(1), UUID.randomUUID(), "Ana",
            UUID.randomUUID(), "lumberjack");
        assertFalse(result.ok(), "the building belongs to somebody else");
        assertEquals("Здание принадлежит другому предприятию", result.reason(), "the reason is clear");
    }

    @Test void theFullBuildingRefusesTheWorker() {
        UUID worker = UUID.randomUUID();
        var hired = KingdomWorkplace.hire(building(1), worker, "Ana", OWNER, "lumberjack");
        var result = KingdomWorkplace.hire(hired.building(), UUID.randomUUID(), "Beto", OWNER, "lumberjack");
        assertFalse(result.ok(), "there is no free place");
        assertEquals("В здании нет свободных рабочих мест", result.reason(), "the reason is clear");
    }

    @Test void theUnknownProfessionIsRefused() {
        var result = KingdomWorkplace.hire(building(1), UUID.randomUUID(), "Ana", OWNER, "dragon");
        assertFalse(result.ok(), "the profession does not exist");
        assertTrue(result.reason().contains("Неизвестная профессия"), "the reason is clear");
    }

    @Test void theWorkerIsHiredOnlyOnce() {
        UUID worker = UUID.randomUUID();
        var hired = KingdomWorkplace.hire(building(2), worker, "Ana", OWNER, "lumberjack");
        var again = KingdomWorkplace.hire(hired.building(), worker, "Ana", OWNER, "lumberjack");
        assertTrue(again.ok(), "the hire of a hired worker is not a failure");
        assertEquals(1, again.building().workers().size(), "the worker is not hired twice");
    }

    @Test void theReleasedWorkerFreesHisSlot() {
        UUID worker = UUID.randomUUID();
        var hired = KingdomWorkplace.hire(building(1), worker, "Ana", OWNER, "lumberjack");
        var released = KingdomWorkplace.release(hired.building(), worker);
        assertTrue(released.ok(), "the worker is released");
        assertNull(released.building().slotOf(worker), "the slot is free");
        assertTrue(released.building().full() == false, "the building has a free place");
    }

    @Test void theStrangerIsNotReleased() {
        var result = KingdomWorkplace.release(building(1), UUID.randomUUID());
        assertFalse(result.ok(), "the worker does not work here");
        assertEquals("Работник не нанят в этом здании", result.reason(), "the reason is clear");
    }

    @Test void theLevelRaisesTheQualityOfTheWork() {
        var low = KingdomWorkplace.building(ENTERPRISE, "LUMBER", OWNER, 0, "lumberjack", List.of());
        var high = KingdomWorkplace.building(ENTERPRISE, "LUMBER", OWNER, 4, "lumberjack", List.of());
        assertTrue(high.quality() > low.quality(), "the level of the building is its quality");
    }
}
