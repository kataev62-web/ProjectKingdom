package ru.projectkingdom.state;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.npc.KingdomCivicsData;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Земельные договоры: аренда, срок, продление, задолженность и прекращение.
 *
 * <p>Земля не продаётся навсегда: проверяется, что договор аренды имеет
 * срок, что новый договор не стирает старый долг и что прекращение
 * освобождает участок.
 */
class KingdomLandContractTest {

    private static final String DIMENSION = "minecraft:overworld";
    private static final long DAY = 24L * 60 * 60 * 1000L;

    private static KingdomCivicsData world(UUID mayor) {
        var civics = new KingdomCivicsData();
        civics.foundTown(mayor, "Хутор");
        civics.claim(mayor, DIMENSION, 3, 4);
        return civics;
    }

    @Test void signReservationSurvivesReloadExcludesOtherTenantsAndExpiresWithoutLandRights() {
        UUID mayor=UUID.randomUUID(),tenant=UUID.randomUUID(),other=UUID.randomUUID();
        var civics=world(mayor);
        assertTrue(civics.offerLease(mayor,DIMENSION,3,4,100L,7*DAY));
        assertTrue(civics.reserveLease(tenant,DIMENSION,3,4,1000L));
        assertNull(civics.plot(DIMENSION,3,4).tenant());
        assertNull(civics.leaseContract(DIMENSION,3,4));
        var restored=KingdomCivicsData.load(civics.save(new net.minecraft.nbt.CompoundTag()));
        assertEquals(tenant,restored.leaseReservation(DIMENSION,3,4,1001L).tenant());
        assertFalse(restored.reserveLease(other,DIMENSION,3,4,1001L));
        assertFalse(restored.acceptLease(other,DIMENSION,3,4,1001L));
        assertTrue(restored.canAcceptLease(tenant,DIMENSION,3,4,1001L));
        assertNull(restored.leaseReservation(DIMENSION,3,4,1000L+DAY));
        assertTrue(restored.reserveLease(other,DIMENSION,3,4,1000L+DAY));
        assertTrue(restored.acceptLease(other,DIMENSION,3,4,1001L+DAY));
        assertNull(restored.leaseReservation(DIMENSION,3,4,1002L+DAY));
    }

    @Test void aLeaseHasATermAndIsAcceptedOnlyAfterThePayment() {
        UUID mayor = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        var civics = world(mayor);
        assertTrue(civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY));
        assertNotNull(civics.leaseOffer(DIMENSION, 3, 4));
        assertTrue(civics.canAcceptLease(tenant, DIMENSION, 3, 4, 1000L));
        assertTrue(civics.acceptLease(tenant, DIMENSION, 3, 4, 1000L));
        var contract = civics.leaseContract(DIMENSION, 3, 4);
        assertNotNull(contract);
        assertEquals(tenant, contract.tenant());
        assertEquals(mayor, contract.landlord());
        assertEquals(1000L + 30 * DAY, contract.expiresAt());
        assertEquals(tenant, civics.plot(DIMENSION, 3, 4).tenant());
    }

    @Test void aLandlordCannotLeaseToItself() {
        UUID mayor = UUID.randomUUID();
        var civics = world(mayor);
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        assertFalse(civics.canAcceptLease(mayor, DIMENSION, 3, 4, 1000L));
    }

    @Test void anExpiredLeaseBecomesADebtAndKeepsIt() {
        UUID mayor = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        var civics = world(mayor);
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        civics.acceptLease(tenant, DIMENSION, 3, 4, 1000L);
        long expired = 1000L + 31 * DAY;
        assertTrue(civics.clearExpiredLease(DIMENSION, 3, 4, expired));
        assertNull(civics.leaseContract(DIMENSION, 3, 4));
        var debt = civics.leaseDebt(DIMENSION, 3, 4);
        assertNotNull(debt, "просроченная аренда становится задолженностью");
        assertEquals(100L, debt.copper());
        assertNull(civics.plot(DIMENSION, 3, 4).tenant(), "участок освобождается");
    }

    @Test void aNewLeaseDoesNotEraseTheOldDebt() {
        UUID mayor = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        var civics = world(mayor);
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        civics.acceptLease(tenant, DIMENSION, 3, 4, 1000L);
        civics.clearExpiredLease(DIMENSION, 3, 4, 1000L + 31 * DAY);
        civics.offerLease(mayor, DIMENSION, 3, 4, 50L, 30 * DAY);
        assertFalse(civics.canAcceptLease(tenant, DIMENSION, 3, 4, 2000L),
                "при старом долге новый договор не принимается");
        assertNotNull(civics.leaseDebt(DIMENSION, 3, 4));
    }

    @Test void theDebtIsPaidInPartsAndDisappearsOnlyWhenItIsFull() {
        UUID mayor = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        var civics = world(mayor);
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        civics.acceptLease(tenant, DIMENSION, 3, 4, 1000L);
        civics.clearExpiredLease(DIMENSION, 3, 4, 1000L + 31 * DAY);
        assertTrue(civics.canPayLeaseDebt(tenant, DIMENSION, 3, 4, 40L));
        assertTrue(civics.recordLeaseDebtPayment(tenant, DIMENSION, 3, 4, 40L));
        assertEquals(60L, civics.leaseDebt(DIMENSION, 3, 4).copper());
        assertTrue(civics.recordLeaseDebtPayment(tenant, DIMENSION, 3, 4, 60L));
        assertNull(civics.leaseDebt(DIMENSION, 3, 4));
        assertFalse(civics.canPayLeaseDebt(tenant, DIMENSION, 3, 4, 1L));
    }

    @Test void aLeaseIsRenewedWithoutLosingTheTerm() {
        UUID mayor = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        var civics = world(mayor);
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        civics.acceptLease(tenant, DIMENSION, 3, 4, 1000L);
        assertTrue(civics.canRenewLease(tenant, DIMENSION, 3, 4, 2000L));
        assertTrue(civics.renewLease(tenant, DIMENSION, 3, 4, 2000L, 100L, 30 * DAY));
        assertEquals(1000L + 60 * DAY, civics.leaseContract(DIMENSION, 3, 4).expiresAt());
    }

    @Test void theSurrenderFreesThePlotAndTheContract() {
        UUID mayor = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        var civics = world(mayor);
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        civics.acceptLease(tenant, DIMENSION, 3, 4, 1000L);
        assertTrue(civics.surrenderLease(tenant, DIMENSION, 3, 4));
        assertNull(civics.leaseContract(DIMENSION, 3, 4));
        assertNull(civics.plot(DIMENSION, 3, 4).tenant());
        assertFalse(civics.activeTenant(tenant, DIMENSION, 3, 4, 2000L));
    }

    @Test void theLandIsNeverSoldForever() {
        UUID mayor = UUID.randomUUID();
        var civics = world(mayor);
        // The plot belongs to the mayor, and the only way to hand it to
        // another player is a lease with a term.
        assertEquals(mayor, civics.plotOwner(DIMENSION, 3, 4));
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        assertNotNull(civics.leaseOffer(DIMENSION, 3, 4));
        assertNull(civics.leaseContract(DIMENSION, 3, 4),
                "без принятия договора аренды участок не переходит");
    }

    @Test void theLeaseSurvivesSaveAndRestore() {
        UUID mayor = UUID.randomUUID();
        UUID tenant = UUID.randomUUID();
        var civics = world(mayor);
        civics.offerLease(mayor, DIMENSION, 3, 4, 100L, 30 * DAY);
        civics.acceptLease(tenant, DIMENSION, 3, 4, 1000L);
        var restored = KingdomCivicsData.load(civics.save(new net.minecraft.nbt.CompoundTag()));
        var contract = restored.leaseContract(DIMENSION, 3, 4);
        assertNotNull(contract);
        assertEquals(tenant, contract.tenant());
        assertEquals(1000L + 30 * DAY, contract.expiresAt());
        assertEquals(tenant, restored.plot(DIMENSION, 3, 4).tenant());
    }
}
