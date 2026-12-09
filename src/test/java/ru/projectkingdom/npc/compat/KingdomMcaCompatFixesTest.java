package ru.projectkingdom.npc.compat;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.npc.KingdomProfessionRegistry;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Совместимость с MCA: одна система переселения, свои профессии и свои кнопки.
 */
final class KingdomMcaCompatFixesTest {

    private static String source(String name) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + name));
    }

    @Test void theArrivalsOfMcaAtTheInnsAreClosed() {
        String settings = "{\"innSpawnsAdventurers\": true, \"innSpawnsCultists\": true,"
                + " \"innSpawnsWanderingTraders\": true, \"worldGossip\": true}";
        String patched = KingdomMcaImmigration.patchText(settings);
        assertFalse(patched.contains("\"innSpawnsAdventurers\": true"));
        assertFalse(patched.contains("\"innSpawnsCultists\": true"));
        assertFalse(patched.contains("\"innSpawnsWanderingTraders\": true"));
        assertTrue(patched.contains("\"worldGossip\": true"),
                "остальные настройки MCA не меняются");
        assertEquals(patched, KingdomMcaImmigration.patchText(patched),
                "повторная правка ничего не ломает");
    }

    @Test void everyProfessionOfTheRegistryHasItsOwnIdentity() {
        for (var profession : KingdomProfessionRegistry.all()) {
            if ("free".equals(profession.id())) continue;
            String identity = KingdomMcaEmployment.professionId(profession.id());
            assertNotEquals("minecraft:none", identity,
                    "профессия " + profession.id() + " осталась бы без личности в MCA");
        }
        assertEquals("minecraft:farmer", KingdomMcaEmployment.professionId("farmer"));
        assertEquals("minecraft:toolsmith", KingdomMcaEmployment.professionId("smith"));
        assertEquals("mca:guard", KingdomMcaEmployment.professionId("guard"));
        assertEquals("kingdomnpc:miner", KingdomMcaEmployment.professionId("miner"));
        assertEquals("kingdomnpc:lumberjack", KingdomMcaEmployment.professionId("lumberjack"));
        assertEquals("minecraft:none", KingdomMcaEmployment.professionId("unknown"));
        assertEquals("minecraft:none", KingdomMcaEmployment.professionId(null));
    }

    @Test void theProfessionOfAResidentIsNotTakenAwayByMca() throws Exception {
        String employment = source("npc/compat/KingdomMcaEmployment.java");
        assertTrue(employment.contains("KingdomProfession"),
                "профессия жителя принадлежит Королевству");
        String guard = source("npc/compat/mixin/KingdomMcaGuardMixin.java");
        assertTrue(guard.contains("isProfessionImportant"),
                "MCA не должен считать профессию жителя неважной");
        assertTrue(guard.contains("KingdomMcaEmployment.keepsProfession"),
                "стража MCA не берёт лесорубов и шахтёров");
    }

    @Test void theButtonOfMcaLeadsToTheEnterprisesOfTheKingdom() throws Exception {
        String workplace = source("npc/compat/mixin/KingdomMcaWorkplaceMixin.java");
        assertTrue(workplace.contains("setWorkplace"), "перехватывается поиск рабочего места MCA");
        assertTrue(workplace.contains("OpenKingdomMcaManagementPacket.open"),
                "кнопка «Работа» открывает предприятия Королевства");
        assertTrue(source("npc/compat/KingdomMcaWorkplace.java").contains("handled"));
    }

    @Test void theButtonsOfTheKingdomSurviveTheLayoutOfMca() throws Exception {
        String screen = source("npc/compat/mixin/KingdomMcaScreenMixin.java");
        assertTrue(screen.contains("setLayout"), "кнопки добавляются после сборки дерева MCA");
        assertTrue(screen.contains("@At(\"TAIL\")"), "кнопки добавляются в хвосте раскладки");
        String config = Files.readString(Path.of("src/main/resources/kingdomnpc.compat.mixins.json"));
        assertTrue(config.contains("KingdomMcaScreenMixin"));
        assertTrue(config.contains("KingdomMcaWorkplaceMixin"));
        assertTrue(config.contains("KingdomMcaGuardMixin"));
        String toml = Files.readString(Path.of("src/main/resources/META-INF/mods.toml"));
        assertTrue(toml.contains("[[mixins]]"),
                "конфигурация миксинов регистрируется в mods.toml");
        assertTrue(toml.contains("kingdomnpc.compat.mixins.json"));
    }

    @Test void theImmigrationOfMcaIsClosedOncePerServer() throws Exception {
        String immigration = source("npc/compat/KingdomMcaImmigration.java");
        assertTrue(immigration.contains("innSpawnsAdventurers"));
        assertTrue(immigration.contains("innSpawnsCultists"));
        assertTrue(immigration.contains("innSpawnsWanderingTraders"));
        String mod = source("npc/KingdomNpcMod.java");
        assertTrue(mod.contains("KingdomMcaImmigration.applyOnce()"),
                "иммиграция MCA закрывается один раз за сервер");
    }
}
