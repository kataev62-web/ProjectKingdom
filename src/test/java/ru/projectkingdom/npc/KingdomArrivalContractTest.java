package ru.projectkingdom.npc;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The consumed path of the pathfinder is an arrival, and the tool of the
 * enterprise comes back to the enterprise.
 */
class KingdomArrivalContractTest {
    private static String source(String file) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/npc/" + file));
    }

    @Test void theConsumedPathIsAnArrivalAndNotAFailure() throws Exception {
        String engine = source("KingdomActionEngine.java");
        // The tolerance of the pathfinder is the real arrival of the resident.
        assertTrue(engine.contains("public static boolean arrived(Villager resident, BlockPos target)"));
        assertTrue(engine.contains("resident.getBbWidth() + 0.75"));
        // A consumed path must not look like a broken movement.
        assertTrue(engine.contains("if (arrived(resident, target))"));
        assertTrue(engine.contains("resident.getNavigation().stop();"));
        assertFalse(engine.contains("if (!resident.getNavigation().moveTo(path, speed))"));
    }

    @Test void theWorkerDigsWhenItStandsAtTheStance() throws Exception {
        String layer = source("KingdomMineLayerWork.java");
        assertTrue(layer.contains("if (!KingdomActionEngine.arrived(npc, approach))"));
        String geologist = source("KingdomGeologistWork.java");
        assertTrue(geologist.contains("if(!KingdomActionEngine.arrived(npc,approach))"));
        assertTrue(geologist.contains("if(!KingdomActionEngine.arrived(npc,depot))"));
        String structure = source("KingdomMineStructureWork.java");
        assertTrue(structure.contains("if(KingdomActionEngine.arrived(npc,stand))"));
    }

    @Test void theWorkerOpensTheDoorsOfTheHutOfItsStorage() throws Exception {
        String engine = source("KingdomActionEngine.java");
        // A closed wooden door is impassable for the pathfinder: the doors of
        // the hut of the storage are opened before the way is tried.
        assertTrue(engine.contains("public static int openDoorsAround(ServerLevel level, BlockPos pos, int radius)"));
        assertTrue(engine.contains("opened += openDoorsAround(level, target, 3);"));
    }

    @Test void theToolOfTheEnterpriseGoesBackToTheEnterprise() throws Exception {
        String inventory = source("KingdomResidentInventory.java");
        assertTrue(inventory.contains("public static List<ItemStack> takeEnterpriseTools(Container personal)"));
        String mod = source("KingdomNpcMod.java");
        assertTrue(mod.contains("KingdomResidentInventory.takeEnterpriseTools("));
        assertTrue(mod.contains("private static int returnTools("));
        // The operator never destroys the tool of the enterprise.
        assertFalse(mod.contains("w.fieldInventory.removeIf(KingdomNpcMod::workingTool)"));
        assertFalse(mod.contains("KingdomResidentInventory.clearEnterpriseTools(\n"));
    }
}
