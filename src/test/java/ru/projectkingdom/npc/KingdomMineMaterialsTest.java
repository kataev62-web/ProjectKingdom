package ru.projectkingdom.npc;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Материалы шахтёра: настил — доски, ограждение — забор.
 *
 * <p>Забор TFC лежит в пространстве имён досок
 * ({@code tfc:wood/planks/oak_fence}), поэтому прежнее распознавание по
 * началу названия считало забор настилом. Теги Minecraft разделяют эти
 * материалы, и данные тегов проверяются здесь напрямую.
 */
final class KingdomMineMaterialsTest {

    private static String tag(String path) throws Exception {
        try (InputStream stream = KingdomMineMaterialsTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, "тег Minecraft не найден: " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test void theDeckTagNeverContainsAFence() throws Exception {
        String planks = tag("/data/minecraft/tags/blocks/planks.json");
        assertFalse(planks.contains("oak_fence"), "забор не входит в настил");
        assertFalse(planks.contains("oak_log_fence"));
        assertTrue(planks.contains("oak_planks"), "доски входят в настил");
    }

    @Test void theFenceTagContainsOnlyFences() throws Exception {
        String fences = tag("/data/minecraft/tags/blocks/wooden_fences.json");
        assertTrue(fences.contains("oak_fence"), "забор входит в ограждение");
        assertFalse(fences.contains("oak_planks"), "доски не входят в ограждение");
    }

    @Test void theMaterialsAreRecognizedByTagsAndNotByTheName() throws Exception {
        String source = Files.readString(Path.of(
                "src/main/java/ru/projectkingdom/npc/KingdomMineStructureWork.java"));
        assertFalse(source.contains("startsWith(\"tfc:wood/planks/\")"),
                "материал не распознаётся по части названия");
        assertFalse(source.contains("endsWith(\"_planks\")"));
        assertTrue(source.contains("ItemTags.PLANKS"), "настил — это доски");
        assertTrue(source.contains("BlockTags.PLANKS"), "настил — это блоки досок");
        assertTrue(source.contains("ItemTags.WOODEN_FENCES"), "ограждение — это заборы");
        assertTrue(source.contains("BlockTags.WOODEN_FENCES"));
    }
}
