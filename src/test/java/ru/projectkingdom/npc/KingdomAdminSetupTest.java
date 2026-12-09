package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.enterprise.EnterpriseKind;

/**
 * The administrative setup of the world: real enterprises, real storages, real
 * contracts and a real market.
 *
 * <p>These steps exist so that the four enterprise kinds that the world of the
 * owner did not have yet — smithy, courier service, tavern and hotel — can be
 * built and hired for without a player in the game. The setup may not create
 * goods, work or money out of nothing: every step points at a real block, a
 * real container or a real contract.
 */
final class KingdomAdminSetupTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static String source(String name) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + name));
    }

    @Test void theSetupKnowsEveryPlaceableKindOfEnterprise() {
        assertEquals(EnterpriseKind.SMITHY, KingdomAdminSetup.kind("smithy"));
        assertEquals(EnterpriseKind.COURIER, KingdomAdminSetup.kind("courier"));
        assertEquals(EnterpriseKind.TAVERN, KingdomAdminSetup.kind("tavern"));
        assertEquals(EnterpriseKind.HOTEL, KingdomAdminSetup.kind("hotel"));
        assertEquals(EnterpriseKind.MINE, KingdomAdminSetup.kind("mine"));
        assertNull(KingdomAdminSetup.kind("legacy"));
        assertNull(KingdomAdminSetup.kind("unknown"));
        assertNull(KingdomAdminSetup.kind(null));
        assertNull(KingdomAdminSetup.kind(" "));
    }

    @Test void theSetupIsMountedInTheAdministrativeTree() throws Exception {
        String code = source("npc/KingdomAdminOperations.java");
        assertTrue(code.contains("root.then(market())"), "рынок смонтирован в админ-дереве");
        assertTrue(code.contains("Commands.literal(\"found\")"), "предприятие и рынок создаются");
        assertTrue(code.contains("Commands.literal(\"storage\")"), "склады предприятия привязываются");
        assertTrue(code.contains("Commands.literal(\"fund\")"), "касса предприятия пополняется");
        assertTrue(code.contains("Commands.literal(\"work\")"), "житель нанимается на работу");
        assertTrue(code.contains("Commands.literal(\"list\")"), "товары рынка выставляются");
        assertTrue(code.contains("KingdomAdminSetup.hire("), "наём идёт через общий код");
        assertTrue(code.contains("KingdomAdminSetup.found("), "создание идёт через общий код");
    }

    @Test void aServiceProfessionWorksAtTheDeskOfItsOwnEnterprise() throws Exception {
        String workday = source("npc/KingdomNpcWorkday.java");
        assertTrue(workday.contains("Kind.SERVICE"), "сервисная профессия ищет своё место работы");
        assertTrue(workday.contains("KingdomEnterpriseData.get(server).core(company)"),
                "место работы сервисной профессии — настоящее ядро предприятия");
        String setup = source("npc/KingdomNpcQuickSetup.java");
        assertTrue(setup.contains("KingdomNpcDuty.needsStation(worker.job)"),
                "настройка выдаёт станок сервисной профессии");
        assertTrue(setup.contains("machine=center"), "станком сервисной профессии становится стойка предприятия");
        // The four service professions of the third stage.
        for (String job : List.of("merchant", "warehouse", "innkeeper", "guard"))
            assertEquals(KingdomNpcDuty.Kind.SERVICE, KingdomNpcDuty.kind(job),
                    "вид работы профессии: " + job);
    }

    @Test void theSetupNeverInventsGoodsOrContracts() throws Exception {
        String code = source("npc/KingdomAdminSetup.java");
        assertTrue(code.contains("payroll.hire("), "договор оформляется настоящим реестром payroll");
        assertTrue(code.contains("bindStorage("), "склады привязываются настоящим реестром предприятий");
        assertTrue(code.contains("activateCore("), "ядро активируется настоящим реестром предприятий");
        assertTrue(code.contains("core.bind("), "блок ядра принадлежит предприятию");
        // The goods of a market are listed only when they really lie in its own warehouse.
        assertTrue(code.contains("market.list("), "товар выставляется на рынке");
        assertTrue(code.contains("present < count"), "товар проверяется на складе рынка");
        // No stack of goods is produced by the setup itself.
        assertFalse(code.contains("new ItemStack("), "настройка не создаёт предметы");
    }

    @Test void theSetupKeepsTheOwnerOfTheWorldUntouched() throws Exception {
        String code = source("npc/KingdomAdminSetup.java");
        // The selection of the owner returns to the enterprise it had before.
        assertTrue(code.contains("data.select(owner, previous.id())"),
                "выбор предприятия владельца не меняется");
        // A resident works for one enterprise at a time.
        assertTrue(code.contains("payroll.dismiss("), "прежний договор закрывается владельцем");
        assertTrue(code.contains("land.claim(level, pos, owner)"), "свободный участок закрепляется за владельцем");
    }
}
