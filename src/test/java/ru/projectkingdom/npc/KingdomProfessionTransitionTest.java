package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The profession of a resident changes only by the explicit will of the owner.
 *
 * <p>An autonomous hire under the mandate of an enterprise never rewrites the
 * trade of a resident and nobody is paid twice for the same work.
 */
final class KingdomProfessionTransitionTest {
    private static String src(String path) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + path));
    }

    @Test void autonomousHireKeepsTheTradeOfTheResident() {
        assertEquals("miner", KingdomProfessionPolicy.resolveJob("miner", "builder", false));
        assertTrue(KingdomProfessionPolicy.conflicts("miner", "builder"));
        assertFalse(KingdomProfessionPolicy.conflicts("miner", "miner"));
        assertFalse(KingdomProfessionPolicy.conflicts("free", "miner"));
        assertEquals("PROFESSION_MISMATCH", KingdomProfessionPolicy.MISMATCH);
        // A resident without a trade yet receives the first one.
        assertEquals("miner", KingdomProfessionPolicy.resolveJob("free", "miner", false));
        assertEquals("miner", KingdomProfessionPolicy.resolveJob(null, "miner", false));
    }

    @Test void temporaryDefenseKeepsTheProfession() {
        assertEquals("miner", KingdomProfessionPolicy.afterTemporaryDefense("miner"));
        assertEquals("free", KingdomProfessionPolicy.afterTemporaryDefense(null));
    }

    @Test void explicitOwnerChangesTheProfessionAndTheCareerKeepsEveryStep() {
        assertEquals("builder", KingdomProfessionPolicy.resolveJob("miner", "builder", true));
        var resident = UUID.randomUUID();
        var enterprise = UUID.randomUUID();
        var development = new KingdomResidentDevelopment();
        development.recordCareer(resident, 7,
                KingdomProfessionPolicy.resolveJob("miner", "builder", true), enterprise);
        var career = development.careerOf(resident);
        assertEquals(1, career.size());
        assertEquals("builder", career.get(0).job());
        assertEquals(enterprise, career.get(0).enterprise());
    }

    @Test void unknownProfessionIsRefusedByTheAdminCommand() throws Exception {
        assertTrue(KingdomProfessionPolicy.known("miner"));
        assertTrue(KingdomProfessionPolicy.known("Miner"));
        assertFalse(KingdomProfessionPolicy.known("dragon_slayer"));
        assertFalse(KingdomProfessionPolicy.known(null));
        String admin = src("npc/KingdomAdminOperations.java");
        assertTrue(admin.contains("KingdomProfessionPolicy.known("));
        assertTrue(admin.contains("Неизвестная профессия"));
        assertTrue(admin.contains("recordCareer"));
    }

    @Test void mandateHireIsAutonomousAndNeverRewritesTheTrade() throws Exception {
        String behavior = src("npc/KingdomEnterpriseManagerBehavior.java");
        assertTrue(behavior.contains("mandate.offeredDailyWage(), false)"));
        String service = src("npc/KingdomLivingWorldService.java");
        assertTrue(service.contains("KingdomProfessionPolicy.conflicts("));
        assertTrue(service.contains("KingdomProfessionPolicy.MISMATCH"));
    }

    @Test void secondActiveContractOfAnotherEnterpriseIsRefused() {
        var worker = UUID.randomUUID();
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var active = List.of(new KingdomEnterprisePayrollData.Employment(first, worker, 10, 0, 0, true));
        assertTrue(KingdomEnterprisePayrollData.employedElsewhere(active, second, worker));
        assertFalse(KingdomEnterprisePayrollData.employedElsewhere(active, first, worker));
        var closed = List.of(new KingdomEnterprisePayrollData.Employment(first, worker, 10, 0, 0, false));
        assertFalse(KingdomEnterprisePayrollData.employedElsewhere(closed, second, worker));
    }

    @Test void cityAndEnterpriseNeverPayTheSameWorkerTwice() {
        var worker = UUID.randomUUID();
        var firm = UUID.randomUUID();
        var city = List.of(new KingdomPayrollData.Contract(firm, worker, 10, 0, 0));
        var enterprise = List.of(new KingdomEnterprisePayrollData.Employment(firm, worker, 10, 0, 0, true));
        assertTrue(KingdomPayrollData.paidByEnterpriseToo(enterprise, worker));
        assertTrue(KingdomEnterprisePayrollData.paidByCityToo(city, worker));
        assertFalse(KingdomPayrollData.paidByEnterpriseToo(List.of(), worker));
        assertFalse(KingdomEnterprisePayrollData.paidByCityToo(List.of(), worker));
    }
}
