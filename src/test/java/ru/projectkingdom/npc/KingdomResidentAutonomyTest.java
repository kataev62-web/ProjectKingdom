package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

final class KingdomResidentAutonomyTest {
    @Test void failedAttemptDoesNotReplayAfterRestartOrClockRewind() {
        var data = new KingdomResidentAutonomyData(); var resident = UUID.randomUUID();
        assertTrue(data.begin(resident, 4)); data.reason(resident, "нет реальных монет");
        var loaded = KingdomResidentAutonomyData.load(data.save(new CompoundTag()));
        assertFalse(loaded.begin(resident, 4)); assertFalse(loaded.begin(resident, 3));
        assertEquals("нет реальных монет", loaded.reason(resident));
        assertTrue(loaded.begin(resident, 5));
    }
    @Test void oldSaveGrantsNoManagerAuthority() {
        assertNull(KingdomResidentAutonomyData.load(new CompoundTag()).mandate(UUID.randomUUID()));
    }
    @Test void mandateRetainsSpecificManagerAndBudget() {
        var data = new KingdomResidentAutonomyData(); var firm = UUID.randomUUID(); var manager = UUID.randomUUID();
        var mandate = new KingdomResidentAutonomyData.Mandate(UUID.randomUUID(), manager, 20, 5, 3);
        data.mandate(firm, mandate);
        assertEquals(mandate, KingdomResidentAutonomyData.load(data.save(new CompoundTag())).mandate(firm));
        assertThrows(IllegalArgumentException.class, () -> new KingdomResidentAutonomyData.Mandate(UUID.randomUUID(), manager, -1, 5, 3));
    }
    @Test void hiringReservesExistingPayrollAndPhysicalCash() {
        assertTrue(KingdomEnterpriseManagerBehavior.canHire(1, 3, 10, 5, 20, 20));
        assertFalse(KingdomEnterpriseManagerBehavior.canHire(1, 3, 10, 5, 14, 20));
        assertFalse(KingdomEnterpriseManagerBehavior.canHire(1, 3, 10, 5, 20, 14));
        assertFalse(KingdomEnterpriseManagerBehavior.canHire(3, 3, 10, 5, 20, 20));
        assertFalse(KingdomEnterpriseManagerBehavior.canHire(1, 3, Long.MAX_VALUE, 5, Long.MAX_VALUE, Long.MAX_VALUE));
    }
    @Test void reserveForNeedsCannotBeSpentOnBusiness() {
        assertEquals(0, KingdomResidentAutonomy.businessBudget(100, 120));
        assertEquals(80, KingdomResidentAutonomy.businessBudget(200, 120));
        assertEquals(0, KingdomResidentAutonomy.businessBudget(-1, 0));
    }
    @Test void actualEnterpriseIdsAndLegacyIdsMapToWorkingProfessions() {
        var expected = java.util.Map.of("lumber", "lumberjack", "forestry", "lumberjack",
                "smithy", "smith", "smith", "smith", "bakery", "baker", "pottery", "potter",
                "textile", "weaver", "tannery", "tanner");
        expected.forEach((kind, job) -> assertEquals(job, KingdomResidentLife.jobOf(kind)));
        assertNull(KingdomResidentLife.jobOf("legacy"));
        assertNull(KingdomResidentLife.jobOf(null));
    }
    @Test void jobRankingUsesCanonicalExperienceBeforeAptitudeAndWages() {
        var resident = UUID.randomUUID();
        var mine = new KingdomResidentLife.Vacancy(UUID.randomUUID(), "mine", "miner", 1);
        var lumber = new KingdomResidentLife.Vacancy(UUID.randomUUID(), "lumber", "lumberjack", 999);
        var skills = java.util.Map.of("mining", new KingdomResidentDevelopment.Skill("mining", 1, 150),
                "forestry", new KingdomResidentDevelopment.Skill("forestry", 1, 120));
        assertTrue(KingdomResidentLife.vacancyOrder(resident, skills).compare(mine, lumber) < 0);
        int expected = Integer.compare(KingdomLivingWorldService.aptitude(resident, lumber.job()),
                KingdomLivingWorldService.aptitude(resident, mine.job()));
        if (expected != 0)
            assertEquals(Integer.signum(expected), Integer.signum(
                    KingdomResidentLife.vacancyOrder(resident, java.util.Map.of()).compare(mine, lumber)));
    }

}
