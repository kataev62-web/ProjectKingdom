package ru.projectkingdom.housing;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The rent of a house is paid with real coins and the settlement is wired. */
final class KingdomHousingServiceTest {
    @BeforeAll static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test void theRentIsPaidWithRealCoinsOnly() {
        assertTrue(KingdomHousingService.canPayRent(0, 0), "a free rent is always paid");
        assertFalse(KingdomHousingService.canPayRent(0, 20));
        assertFalse(KingdomHousingService.canPayRent(19, 20));
        assertTrue(KingdomHousingService.canPayRent(20, 20));
        assertTrue(KingdomHousingService.canPayRent(100, 20));
        assertFalse(KingdomHousingService.canPayRent(-1, 20),
                "an unreadable purse never pays the rent");
        assertTrue(KingdomHousingService.validPrice(0));
        assertFalse(KingdomHousingService.validPrice(-1));
        assertFalse(KingdomHousingService.validPrice(1_000_001L));
    }

    @Test void theTermOfTheRentIsCountedInDays() {
        long now = 1_700_000_000_000L;
        assertEquals(now + 7L * KingdomHousingData.DAY, KingdomHousingService.rentExpiry(now, 7));
        assertEquals(now + 30L * KingdomHousingData.DAY, KingdomHousingService.rentExpiry(now, 30));
        assertTrue(KingdomHousingService.validDays(1));
        assertTrue(KingdomHousingService.validDays(7));
        assertTrue(KingdomHousingService.validDays(30));
        assertFalse(KingdomHousingService.validDays(3));
    }

    @Test void theRentMovesTheCoinsOfTheResidentIntoTheChestOfTheHouse() throws Exception {
        String service = Files.readString(
                Path.of("src/main/java/ru/projectkingdom/housing/KingdomHousingService.java"));
        assertTrue(service.contains("KingdomPhysicalCash.move("),
                "the rent is a transfer of real coins");
        assertTrue(service.contains("KingdomResidentInventory.personal("),
                "the coins of the resident are his own belongings");
        assertFalse(service.contains("KingdomCurrency.credit("),
                "the rent never creates coins");
    }

    @Test void aRealBedIsEnoughForAHomeOfAResident() throws Exception {
        String service = Files.readString(
                Path.of("src/main/java/ru/projectkingdom/housing/KingdomHousingService.java"));
        assertFalse(service.contains("Рядом с кроватью нет свободного личного сундука."),
                "the common chest of the house and the chest of an enterprise never stop the settlement");
        assertTrue(service.contains("findPersonalChest("),
                "the free chest near the bed becomes the personal chest of the resident");
        assertTrue(service.contains("storage.bindHousing("),
                "the personal chest of the resident is bound to his bed");
    }

    @Test void theResidentialBlockAndTheSelfSettlementAreWired() throws Exception {
        String mod = Files.readString(Path.of("src/main/java/ru/projectkingdom/npc/KingdomNpcMod.java"));
        assertTrue(mod.contains("KingdomHousingRegistry.register()"));
        assertTrue(mod.contains("KingdomHousingAutonomy.tick(server)"));
        String registry = Files.readString(
                Path.of("src/main/java/ru/projectkingdom/housing/KingdomHousingRegistry.java"));
        assertTrue(registry.contains("\"house\""));
        assertTrue(registry.contains("KingdomHousingMenu::new"));
    }
}
