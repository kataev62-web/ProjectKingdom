package ru.projectkingdom.housing;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The rules of a house: the capacity, the places and the durable record. */
final class KingdomHousingDataTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static KingdomHousingData.Home home(int capacity, List<KingdomHousingData.Resident> residents,
                                                List<BlockPos> beds) {
        return new KingdomHousingData.Home(UUID.randomUUID(), "minecraft:overworld", new BlockPos(10, 64, 10),
                UUID.randomUUID(), "town", capacity, residents, 20L, 7, beds,
                new BlockPos(11, 64, 10), 0L);
    }

    private static List<BlockPos> beds(int count) {
        java.util.List<BlockPos> beds = new java.util.ArrayList<>();
        for (int i = 0; i < count; i++) beds.add(new BlockPos(10 + i, 64, 11));
        return beds;
    }

    @Test void theCapacityOfAHouseIsBoundedAndTheFreePlacesAreCounted() {
        var empty = home(0, List.of(), beds(3));
        assertEquals(1, empty.capacity(), "a house always has at least one place");
        assertEquals(KingdomHousingData.MAX_CAPACITY, empty.withCapacity(99).capacity());
        assertEquals(2, empty.withCapacity(2).capacity(), "the requested capacity is kept within the bounds");
        assertEquals(1, KingdomHousingService.freeSlots(empty),
                "a place without a bed is not a place a resident can take");
        var two = empty.withCapacity(2).withBeds(beds(2));
        assertEquals(2, KingdomHousingService.freeSlots(two));
    }

    @Test void anOccupiedPlaceIsNeverTakenTwice() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var house = home(2, List.of(), beds(2));
        assertTrue(KingdomHousingService.canOccupy(house, first, 0));
        var occupied = house.withResident(new KingdomHousingData.Resident(first, 0, 42L));
        assertFalse(KingdomHousingService.canOccupy(occupied, second, 0),
                "the place of a resident is not free");
        assertTrue(KingdomHousingService.canOccupy(occupied, second, 1));
        assertTrue(KingdomHousingService.canOccupy(occupied, first, 0),
                "the resident keeps his own place");
        assertEquals(first, occupied.residentBySlot(0).id());
        assertNull(occupied.residentBySlot(1));
        assertEquals(1, KingdomHousingService.freeSlots(occupied));
        assertNull(occupied.withoutResident(first).residentBySlot(0));
        assertEquals(1, KingdomHousingService.freeSlotOf(occupied, second),
                "the place of the resident is not offered to another resident");
    }

    @Test void theRecordOfAHouseSurvivesARestart() {
        var data = new KingdomHousingData();
        var resident = UUID.randomUUID();
        var record = new KingdomHousingData.Home(UUID.randomUUID(), "minecraft:overworld",
                new BlockPos(10, 64, 10), UUID.randomUUID(), "town", 3,
                List.of(new KingdomHousingData.Resident(resident, 1, 12345L)), 45L, 30,
                beds(3), new BlockPos(11, 64, 10), 999L);
        data.put(record);

        var restored = KingdomHousingData.load(data.save(new CompoundTag()));
        var home = restored.home(record.id());
        assertNotNull(home, "the house survives the restart");
        assertEquals(record, home);
        assertEquals(3, home.capacity());
        assertEquals(45L, home.priceCopper());
        assertEquals(30, home.days());
        assertEquals(999L, home.expiresAt());
        assertEquals(beds(3), home.beds());
        assertEquals(resident, home.residentBySlot(1).id());
        assertEquals(12345L, home.resident(resident).paidUntil());
        assertTrue(restored.remove(record.id()));
        assertNull(restored.home(record.id()));
    }
}
