package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.settlement.KingdomTavernImmigration;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Закрепление жилья: кровать и личный сундук, отказ без потери прежнего места.
 *
 * <p>Отказ в заселении не стирает жильё жителя: койка таверны или прежний
 * дом остаются за ним, иначе автономия снова занимает ту же койку.
 */
final class KingdomResidentHomeBindingTest {

    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static KingdomNpcData.Worker worker() {
        var registry = new KingdomNpcData();
        return registry.add(java.util.UUID.randomUUID(), "Житель", "minecraft:overworld", 0L);
    }

    @Test void refusedSettlementKeepsThePreviousPlace() {
        var resident = worker();
        resident.hasHome = true;
        resident.homeIsTemporary = true;
        resident.homeX = 12;
        resident.homeY = 64;
        resident.homeZ = -30;

        var previous = KingdomResidentHome.Previous.of(resident, null);
        // The settlement failed after the place of the resident was changed.
        resident.hasHome = false;
        resident.homeIsTemporary = false;
        resident.homeX = 0;
        resident.homeY = 0;
        resident.homeZ = 0;

        KingdomResidentHome.restore(resident, null, previous);
        assertTrue(resident.hasHome);
        assertTrue(resident.homeIsTemporary);
        assertEquals(12, resident.homeX);
        assertEquals(64, resident.homeY);
        assertEquals(-30, resident.homeZ);
    }

    @Test void aPermanentHomeIsRestoredAsAPermanentHome() {
        var resident = worker();
        resident.hasHome = true;
        resident.homeIsTemporary = false;
        resident.homeX = 100;
        resident.homeY = 70;
        resident.homeZ = 200;

        var previous = KingdomResidentHome.Previous.of(resident, null);
        resident.hasHome = false;
        resident.homeIsTemporary = true;

        KingdomResidentHome.restore(resident, null, previous);
        assertTrue(resident.hasHome);
        assertFalse(resident.homeIsTemporary);
        assertEquals(100, resident.homeX);
        assertEquals(200, resident.homeZ);
    }

    @Test void aMoveFreesThePlaceInTheFormerHouse() {
        var who = java.util.UUID.randomUUID();
        var bed = new BlockPos(1, 64, 1);
        var home = new ru.projectkingdom.housing.KingdomHousingData.Home(
                java.util.UUID.randomUUID(), "minecraft:overworld", new BlockPos(0, 64, 0),
                null, "0d79794e-4733-428d-8dbf-9e41ce327c13", 1,
                java.util.List.of(new ru.projectkingdom.housing.KingdomHousingData.Resident(who, 0, 0L)),
                0, 7, java.util.List.of(bed), null, 0L);
        assertEquals(0, ru.projectkingdom.housing.KingdomHousingService.freeSlots(home),
                "место жителя занято");
        var released = home.withoutResident(who);
        assertNull(released.resident(who), "житель больше не числится в прежнем доме");
        assertEquals(1, ru.projectkingdom.housing.KingdomHousingService.freeSlots(released),
                "кровать прежнего дома снова свободна");
    }

    @Test void oneBunkBelongsToOneResidentOfAnySettlement() {        var registry = new KingdomNpcData();
        var first = registry.add(java.util.UUID.randomUUID(), "Первый", "minecraft:overworld", 0L);
        var second = registry.add(java.util.UUID.randomUUID(), "Второй", "minecraft:overworld", 0L);
        var bunk = new BlockPos(10, 64, 10);

        first.hasHome = true;
        first.homeX = bunk.getX();
        first.homeY = bunk.getY();
        first.homeZ = bunk.getZ();
        first.settlement = "minecraft:overworld:settlement-a";

        assertTrue(KingdomTavernImmigration.bunkTaken(registry, bunk, second.entityId),
                "койка занята независимо от поселения жителя");
        assertFalse(KingdomTavernImmigration.bunkTaken(registry, bunk, first.entityId),
                "житель не занимает собственную койку дважды");
        assertFalse(KingdomTavernImmigration.bunkTaken(registry, new BlockPos(11, 64, 10),
                second.entityId));
    }
}
