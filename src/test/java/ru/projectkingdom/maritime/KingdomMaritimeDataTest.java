package ru.projectkingdom.maritime;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class KingdomMaritimeDataTest {
    @Test void registrationIsExclusiveAndPersistsAcrossReload() {
        KingdomMaritimeData data = new KingdomMaritimeData();
        UUID ship = UUID.randomUUID(), owner = UUID.randomUUID(), other = UUID.randomUUID();
        assertTrue(data.register(ship, owner));
        assertFalse(data.register(ship, other));
        KingdomMaritimeData reloaded = KingdomMaritimeData.load(data.save(new CompoundTag()));
        assertEquals(owner, reloaded.vesselOwner(ship));
        assertFalse(reloaded.register(ship, other));
    }

    @Test void malformedLedgerEntryDoesNotDiscardValidVessel() {
        UUID ship = UUID.randomUUID(), owner = UUID.randomUUID();
        CompoundTag records = new CompoundTag();
        records.putString("bad-id", "not-a-uuid");
        records.putString(ship.toString(), owner.toString());
        CompoundTag root = new CompoundTag(); root.put("Vessels", records);
        assertEquals(owner, KingdomMaritimeData.load(root).vesselOwner(ship));
    }

    @Test void routeAndInTransitShipmentPersistWithoutDuplicatingVesselOwnership() {
        KingdomMaritimeData data = new KingdomMaritimeData();
        UUID owner = UUID.randomUUID(), vessel = UUID.randomUUID();
        assertFalse(data.selectOrLinkRoute(owner, owner, "overworld|source"));
        assertTrue(data.selectOrLinkRoute(owner, owner, "overworld|destination"));
        assertTrue(data.register(vessel, owner));
        assertTrue(data.beginShipment(vessel, owner, "overworld|source"));
        KingdomMaritimeData reloaded = KingdomMaritimeData.load(data.save(new CompoundTag()));
        assertEquals("overworld|destination", reloaded.shipment(vessel).destination());
        assertFalse(reloaded.finishShipment(vessel, owner, "overworld|source"));
        assertTrue(reloaded.finishShipment(vessel, owner, "overworld|destination"));
        assertNull(reloaded.shipment(vessel));
    }
}
