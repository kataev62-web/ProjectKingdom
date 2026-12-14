package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

/**
 * The requirements of a resident.
 *
 * <p>The rules are taken from the requests of MineColonies: one root cause,
 * a priority and a resolver behind the request. The resident shows the same
 * requirement in the sign above him, in the window of the requirements and in
 * the state of the work cycle.
 */
final class KingdomNpcRequestTest {

    private static KingdomNpcRequest request(KingdomNpcRequest.Kind kind, int priority,
                                             String sign, boolean blocking) {
        return new KingdomNpcRequest(kind, priority, sign, "титул", "подробно",
            ItemStack.EMPTY, 0, blocking, KingdomNpcRequest.Action.NONE,
            KingdomNpcRequest.Storage.NONE);
    }

    @Test void theEmptyRequirementIsNeverNull() {
        var request = new KingdomNpcRequest(KingdomNpcRequest.Kind.TOOL, 1, null, null, null,
            null, -3, true, KingdomNpcRequest.Action.NONE, null);
        assertEquals("", request.sign(), "the sign of a requirement is never null");
        assertEquals("", request.title(), "the title of a requirement is never null");
        assertEquals("", request.detail(), "the detail of a requirement is never null");
        assertTrue(request.item().isEmpty(), "the item of a requirement is never null");
        assertEquals(0, request.count(), "the number of the items is never negative");
    }

    @Test void theFirstBlockingRequirementStopsTheWork() {
        var requests = List.of(
            request(KingdomNpcRequest.Kind.REST, 8, "ОТДЫХ", false),
            request(KingdomNpcRequest.Kind.TOOL, 3, "ТОПОР", true),
            request(KingdomNpcRequest.Kind.FOOD, 7, "ЕДА", false));
        var blocker = KingdomNpcRequests.blocking(requests);
        assertNotNull(blocker, "the work is stopped");
        assertEquals("ТОПОР", blocker.sign(), "the sign of the stop is the sign of the requirement");
        assertEquals("ТОПОР", KingdomNpcRequests.sign(requests), "the sign above the resident");
    }

    @Test void theLifeOfTheResidentDoesNotStopTheWork() {
        var requests = List.of(
            request(KingdomNpcRequest.Kind.FOOD, 7, "ЕДА", false),
            request(KingdomNpcRequest.Kind.REST, 8, "ОТДЫХ", false));
        assertNull(KingdomNpcRequests.blocking(requests),
            "the hunger and the tiredness do not stop the work");
        assertEquals("", KingdomNpcRequests.sign(requests), "no sign without a stopped work");
    }

    @Test void theRefusalOfTheStorageBecomesARequirement() {
        var access = KingdomNpcRequests.storage(KingdomWorkerWarehouse.Problem.NO_ACCESS,
            KingdomNpcRequest.Storage.RAW, null);
        assertEquals(KingdomNpcRequest.Kind.ACCESS, access.kind(), "the refusal of the rights");
        assertEquals("Нет прав доступа к складу предприятия", access.title(),
            "the title is the message of the refusal itself");
        assertTrue(access.blocking(), "without the rights the work cannot continue");
        assertEquals("ДОСТУП", access.sign(), "the sign names the cause");

        var notAssigned = KingdomNpcRequests.storage(KingdomWorkerWarehouse.Problem.NOT_ASSIGNED,
            KingdomNpcRequest.Storage.RAW, null);
        assertEquals(KingdomNpcRequest.Kind.STORAGE, notAssigned.kind(), "the storage is not bound");
        assertEquals("Склад предприятия не назначен", notAssigned.title(), "the real cause");
        assertEquals(KingdomNpcRequest.Action.OPEN_MANAGEMENT, notAssigned.action(),
            "the owner binds the storage in the management of the resident");

        var noRoom = KingdomNpcRequests.storage(KingdomWorkerWarehouse.Problem.NO_ROOM,
            KingdomNpcRequest.Storage.FINISHED, null);
        assertEquals(KingdomNpcRequest.Kind.PRODUCT_SPACE, noRoom.kind(), "no place for the goods");
        assertEquals("На складе продукции нет свободного места", noRoom.title(), "the real cause");

        var noMaterials = KingdomNpcRequests.storage(KingdomWorkerWarehouse.Problem.NO_MATERIALS,
            KingdomNpcRequest.Storage.RAW, null);
        assertEquals(KingdomNpcRequest.Kind.MATERIAL, noMaterials.kind(), "the material is missing");
        assertEquals("На складе нет нужных материалов", noMaterials.title(), "the real cause");

        var noPath = KingdomNpcRequests.storage(KingdomWorkerWarehouse.Problem.NO_PATH,
            KingdomNpcRequest.Storage.RAW, null);
        assertEquals(KingdomNpcRequest.Kind.PATH, noPath.kind(), "the path is missing");
        assertEquals("Нет пути к складу предприятия", noPath.title(), "the real cause");
    }

    @Test void theRequirementOfTheResolverStopsTheWorkOfTheMachine() {
        var facts = new KingdomWorkMachine.Facts()
            .rest(false).cargo(false).tool(true).material(true)
            .atStorage(false).atWorkSite(false).workable(true)
            .blocked("Нужен топор TFC (axes_that_log)");
        var step = KingdomWorkMachine.step(KingdomWorkState.WORK, facts.context());
        assertEquals(KingdomWorkState.BLOCKED, step.state(), "the work cannot continue");
        assertTrue(step.blocked(), "the work is stopped");
        assertEquals("Нужен топор TFC (axes_that_log)", step.reason(),
            "the reason is the requirement of the resolver");
    }

    @Test void thePersonalNeedsAreNotAStopOfTheWork() {
        assertTrue(KingdomNpcRequests.personalOnly("Нужна еда"),
            "the hunger is a personal need and not a stop of the work");
        assertTrue(KingdomNpcRequests.personalOnly("Нужен отдых"),
            "the tiredness is a personal need and not a stop of the work");
        assertTrue(KingdomNpcRequests.personalOnly("Нужна защита"),
            "the safety is a personal need and not a stop of the work");
        assertFalse(KingdomNpcRequests.personalOnly("Лесоруб: Нет места для посадки"),
            "the stop of the profession is not a personal need");
        assertFalse(KingdomNpcRequests.personalOnly("Нужна еда | Лесоруб: нужен топор TFC"),
            "the work is stopped together with the personal need");
    }

    @Test void theStopOfTheProfessionStopsTheWorkWithItsCause() {
        var requests = List.of(request(KingdomNpcRequest.Kind.WORK, 6, "РАБОТА", true));
        var blocker = KingdomNpcRequests.blocking(requests);
        assertNotNull(blocker, "the stop of the profession stops the work");
        assertEquals("РАБОТА", KingdomNpcRequests.sign(requests),
            "the sign above the resident names the stop");
        assertEquals("титул", blocker.title(), "the cause of the stop is kept");
    }

    @Test void oneCauseIsOneRequirement() {
        var tool = new KingdomNpcRequest(KingdomNpcRequest.Kind.TOOL, 3, "ТОПОР",
            "Нужен топор TFC (axes_that_log)", "Положите топор на склад сырья.",
            new ItemStack(Items.IRON_AXE), 1, true, KingdomNpcRequest.Action.GIVE_ITEM,
            KingdomNpcRequest.Storage.RAW);
        assertTrue(KingdomNpcRequests.covered(List.of(tool),
                "Лесоруб: нужен топор TFC (axes_that_log)"),
            "the diagnostics name the same cause as the requirement of the tool");
        assertFalse(KingdomNpcRequests.covered(List.of(tool),
                "Лесоруб: Нет места для посадки: рядом дерево или саженец"),
            "another cause needs its own requirement");
        assertFalse(KingdomNpcRequests.covered(List.of(), "Лесоруб: Нет места для посадки"),
            "an empty list covers nothing");
    }

    @Test void theSnapshotShowsTheRequirementsOfTheResident() {
        var worker = new KingdomNpcData.Worker(1, java.util.UUID.randomUUID(), "Аня",
            "minecraft:overworld", 0);
        worker.job = "lumberjack";
        var requests = List.of(
            new KingdomNpcRequest(KingdomNpcRequest.Kind.TOOL, 3, "ТОПОР",
                "Нужен топор TFC (axes_that_log)", "Положите топор на склад сырья.",
                new ItemStack(Items.IRON_AXE), 1, true, KingdomNpcRequest.Action.GIVE_ITEM,
                KingdomNpcRequest.Storage.RAW),
            new KingdomNpcRequest(KingdomNpcRequest.Kind.FOOD, 7, "ЕДА", "Нужна еда",
                "Дайте еду.", new ItemStack(Items.BREAD), 1, false,
                KingdomNpcRequest.Action.FEED, KingdomNpcRequest.Storage.NONE));
        var view = KingdomWorkView.of(worker, new KingdomWorkMachine.Step(
                KingdomWorkState.BLOCKED, "Нужен топор TFC (axes_that_log)", false),
            "LUMBER", "Владелец", "1,2,3", "4,5,6", requests);
        assertEquals(List.of("Нужен топор TFC (axes_that_log)"), view.problems(),
            "the snapshot shows the requirements that stop the work");
        assertFalse(view.problems().contains("Нужна еда"),
            "the food of the resident does not stop the work");
        assertEquals("Аня", view.name(), "the snapshot keeps the name of the resident");
    }
}
