package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The cargo of the enterprise and the assignment of the engine survive the restart.
 *
 * <p>The goods that the enterprise handed over to the resident stay the goods of
 * the enterprise after the restart of the server: the belongings of the resident
 * never reach the storage of the employer and the goods of the employer never
 * disappear. The assignment of the Kingdom Engine also survives the restart, so
 * the engine keeps the ownership of the work of the resident.</p>
 */
final class KingdomNpcCargoPersistenceTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static KingdomNpcData.Worker worker() {
        return new KingdomNpcData.Worker(1, UUID.randomUUID(), "Resident", "minecraft:overworld", 0);
    }

    private static KingdomNpcData.Worker restart(KingdomNpcData.Worker worker) {
        CompoundTag saved = worker.save();
        return KingdomNpcData.Worker.load(saved);
    }

    @Test void theCargoOfTheEnterpriseSurvivesTheRestartOfTheServer() {
        KingdomNpcData.Worker w = worker();
        KingdomProfessionWork.markCargo(w, new ItemStack(Items.COBBLESTONE, 2));
        KingdomProfessionWork.markCargo(w, "minecraft:iron_ingot", 5);
        KingdomNpcData.Worker restored = restart(w);
        assertEquals(2, restored.enterpriseCargo.size(), "реестр груза предприятия пережил перезапуск");
        assertTrue(KingdomProfessionWork.isCargo(restored, new ItemStack(Items.COBBLESTONE)),
                "яблоки остались грузом предприятия");
        assertTrue(KingdomProfessionWork.isCargo(restored, new ItemStack(Items.IRON_INGOT, 5)),
                "слитки остались грузом предприятия");
    }

    @Test void theBelongingsOfTheResidentStayHisOwnAfterTheRestart() {
        KingdomNpcData.Worker w = worker();
        KingdomProfessionWork.markCargo(w, new ItemStack(Items.COBBLESTONE, 1));
        w.fieldInventory.add(new ItemStack(Items.BREAD, 4));
        KingdomNpcData.Worker restored = restart(w);
        assertFalse(KingdomProfessionWork.isCargo(restored, new ItemStack(Items.BREAD)),
                "хлеб жителя не стал грузом предприятия после перезапуска");
        assertTrue(KingdomProfessionWork.isCargo(restored, new ItemStack(Items.COBBLESTONE)),
                "яблоки предприятия остались грузом предприятия");
    }

    @Test void theAssignmentOfTheEngineSurvivesTheRestartOfTheServer() {
        KingdomNpcData.Worker w = worker();
        w.engineAssigned = true;
        KingdomNpcData.Worker restored = restart(w);
        assertTrue(restored.engineAssigned,
                "движок сохранил владение работой жителя после перезапуска");
    }

    @Test void anEmptyCargoIsNoCargo() {
        KingdomNpcData.Worker restored = restart(worker());
        assertTrue(restored.enterpriseCargo.isEmpty(), "пустой реестр груза остаётся пустым");
        assertFalse(KingdomProfessionWork.isCargo(restored, new ItemStack(Items.COBBLESTONE)));
    }
}
