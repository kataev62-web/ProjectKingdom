package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The automaton of the work cycle of a resident.
 *
 * <p>The rules are taken from the working automaton of MineColonies: the
 * priority of the transitions, the separate life of the resident and the
 * idempotent walk. A resident that walks keeps its state, and the work stops
 * only with the real reason.
 */
final class KingdomWorkMachineTest {

    private static KingdomWorkMachine.Facts facts() {
        return new KingdomWorkMachine.Facts()
            .rest(false).cargo(false).tool(true).material(true)
            .atStorage(false).atWorkSite(false).workable(true);
    }

    @Test void theResidentWithGoodsDeliversThemFirst() {
        var step = KingdomWorkMachine.step(KingdomWorkState.IDLE,
            facts().cargo(true).context());
        assertEquals(KingdomWorkState.DELIVER, step.state(),
            "the goods of the enterprise never wait");
        assertTrue(step.waiting(), "the resident is on the way to the finished storage");
    }

    @Test void theResidentAtTheFinishedStorageGivesTheGoods() {
        var step = KingdomWorkMachine.step(KingdomWorkState.DELIVER,
            facts().cargo(true).atStorage(true).context());
        assertEquals(KingdomWorkState.DELIVER, step.state(), "the state does not change");
        assertFalse(step.waiting(), "the resident stands at the storage");
    }

    @Test void theResidentGoesToTheRawStorageForTheTool() {
        var step = KingdomWorkMachine.step(KingdomWorkState.IDLE,
            facts().tool(false).context());
        assertEquals(KingdomWorkState.TO_STORAGE, step.state(), "the tool comes from the storage");
        assertTrue(step.waiting(), "the resident walks and waits");
    }

    @Test void theResidentTakesTheToolAtTheStorage() {
        var step = KingdomWorkMachine.step(KingdomWorkState.TO_STORAGE,
            facts().tool(false).atStorage(true).context());
        assertEquals(KingdomWorkState.TAKE_TOOL, step.state(), "the tool is taken at the storage");
        assertFalse(step.waiting(), "the resident stands at the storage");
    }

    @Test void theWalkIsNeverAFailure() {
        var first = KingdomWorkMachine.step(KingdomWorkState.TO_STORAGE,
            facts().tool(false).context());
        var second = KingdomWorkMachine.step(KingdomWorkState.TO_STORAGE,
            facts().tool(false).context());
        assertEquals(first.state(), second.state(), "the state of a walk does not change");
        assertFalse(first.blocked(), "a walk is not a stopped work");
    }

    @Test void theUnusableStorageStopsTheWorkWithItsReason() {
        var step = KingdomWorkMachine.step(KingdomWorkState.IDLE,
            facts().tool(false).storageProblem("Нет прав доступа к складу предприятия").context());
        assertEquals(KingdomWorkState.BLOCKED, step.state(), "the work cannot continue");
        assertTrue(step.blocked(), "the work is stopped");
        assertEquals("Нет прав доступа к складу предприятия", step.reason(),
            "the reason is the real cause");
    }

    @Test void theRestComesBeforeTheWork() {
        var step = KingdomWorkMachine.step(KingdomWorkState.WORK,
            facts().rest(true).context());
        assertEquals(KingdomWorkState.REST, step.state(), "the life of the resident comes first");
    }

    @Test void theWorkNeedsThePlaceOfTheWork() {
        var step = KingdomWorkMachine.step(KingdomWorkState.TO_WORK,
            facts().atWorkSite(false).context());
        assertEquals(KingdomWorkState.TO_WORK, step.state(), "the resident walks to the workplace");
        assertTrue(step.waiting(), "the resident is on the way");
    }

    @Test void theResidentWorksWhenEverythingIsReady() {
        var step = KingdomWorkMachine.step(KingdomWorkState.TO_WORK,
            facts().atWorkSite(true).context());
        assertEquals(KingdomWorkState.WORK, step.state(), "the work itself is done");
        assertFalse(step.blocked(), "the work is not stopped");
    }

    @Test void theStoppedWorkNamesTheCause() {
        var step = KingdomWorkMachine.step(KingdomWorkState.WORK,
            facts().atWorkSite(true).workable(false)
                .workProblem("Нет места для посадки: рядом дерево или саженец").context());
        assertEquals(KingdomWorkState.BLOCKED, step.state(), "the work cannot continue");
        assertEquals("Нет места для посадки: рядом дерево или саженец", step.reason(),
            "the reason is the real cause");
    }
}
