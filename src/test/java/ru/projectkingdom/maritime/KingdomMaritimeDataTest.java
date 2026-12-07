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
        UUID owner = UUID.randomUUID(), vessel = UUID.randomUUID(), otherOwner = UUID.randomUUID();
        data.registerPort("overworld|source", owner, false, UUID.randomUUID(), null, false, 10, 5);
        data.registerPort("overworld|destination", otherOwner, true, UUID.randomUUID(), null, false, 20, 7);
        assertTrue(data.selectRouteOrigin(owner, owner, "overworld|source"));
        assertTrue(data.linkRouteDestination(owner, "overworld|destination"));
        assertTrue(data.register(vessel, owner));
        assertTrue(data.beginShipment(vessel, owner, "overworld|source", 15, 7));
        KingdomMaritimeData reloaded = KingdomMaritimeData.load(data.save(new CompoundTag()));
        assertEquals("overworld|destination", reloaded.shipment(vessel).destination());
        assertEquals(7, reloaded.shipment(vessel).arrivalFee());
        assertEquals(20, reloaded.port("overworld|destination").farePerStack());
        assertFalse(reloaded.finishShipment(vessel, owner, "overworld|source"));
        assertFalse(reloaded.selectRouteOrigin(owner, owner, "overworld|destination"));
        assertTrue(reloaded.markOriginFeePaid(vessel, owner, 100));
        assertFalse(reloaded.markOriginFeePaid(vessel, owner, 101));
        assertTrue(reloaded.markArrivalFeePaid(vessel, owner, "overworld|destination", 200));
        assertFalse(reloaded.markArrivalFeePaid(vessel, owner, "overworld|destination", 201));
        assertTrue(reloaded.finishShipment(vessel, owner, "overworld|destination"));
        assertNull(reloaded.shipment(vessel));
        assertEquals(2, reloaded.financeFor("overworld|source").size()
                + reloaded.financeFor("overworld|destination").size());
    }

    @Test void financeReceiptIsIdempotentAndPersisted() {
        KingdomMaritimeData data = new KingdomMaritimeData();
        UUID receipt = UUID.randomUUID(), owner = UUID.randomUUID();
        assertTrue(data.recordFinance(receipt,"p",owner,"Плата",50,1));
        assertFalse(data.recordFinance(receipt,"p",owner,"Повтор",50,2));
        KingdomMaritimeData reloaded = KingdomMaritimeData.load(data.save(new CompoundTag()));
        assertEquals(1,reloaded.financeFor("p").size());
        assertFalse(reloaded.recordFinance(receipt,"p",owner,"После перезапуска",50,3));
    }

    @Test void privateDestinationCannotBeLinkedByForeignOwner() {
        KingdomMaritimeData data = new KingdomMaritimeData();
        UUID owner=UUID.randomUUID(), foreign=UUID.randomUUID();
        data.registerPort("source",owner,false,null,null,false,1,1);
        data.registerPort("private",foreign,false,null,null,false,1,1);
        assertTrue(data.selectRouteOrigin(owner,owner,"source"));
        assertFalse(data.linkRouteDestination(owner,"private"));
        data.registerPort("public",foreign,true,null,null,false,1,1);
        assertTrue(data.linkRouteDestination(owner,"public"));
    }
}
