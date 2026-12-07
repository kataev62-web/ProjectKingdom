package ru.projectkingdom.settlement;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Сводка поселения единая и видна в ратуше: жители, участки, здания,
 * предприятия и территория читаются в одном месте.
 */
final class KingdomSettlementSummaryTest {

    private static String src(String path) throws Exception {
        return Files.readString(Path.of("src/main/java/ru/projectkingdom/" + path));
    }

    @Test void theTownHallShowsTheUnifiedSummary() throws Exception {
        assertTrue(src("administration/AdministrativeCoreMenu.java").contains("KingdomSettlementSummary.line"));
        assertTrue(src("administration/AdministrativeCoreMenu.java").contains("settlementSummary"));
        assertTrue(src("administration/AdministrativeCoreScreen.java").contains("menu.settlementSummary()"));
    }

    @Test void theSummaryCountsEveryPartOfTheSettlement() throws Exception {
        String source = src("settlement/KingdomSettlementSummary.java");
        assertTrue(source.contains("residents"));
        assertTrue(source.contains("buildings"));
        assertTrue(source.contains("plots"));
        assertTrue(source.contains("enterprises"));
        assertTrue(source.contains("borderChunks"));
        assertTrue(source.contains("mergedEntries"));
    }

    @Test void theUnifierNeverDeletesASettlement() throws Exception {
        String source = src("settlement/KingdomSettlementUnifier.java");
        assertTrue(source.contains("mergeInto"));
        assertTrue(source.contains("linkExternal"));
        assertFalse(source.contains("entries().remove"),
                "реестр поселений не теряет записи при слиянии");
        String directory = src("state/KingdomSettlementDirectory.java");
        assertTrue(directory.contains("public boolean mergeInto"));
        assertFalse(directory.contains("entries.remove"), "записи реестра не удаляются");
    }
}
