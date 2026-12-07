package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The needs of a resident as the player sees them.
 *
 * <p>Every need has its own line, every line fits the width of the window and
 * no line of the window repeats itself.
 */
final class KingdomResidentNeedsViewTest {

    @BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static KingdomNpcData.Worker worker() {
        var worker = new KingdomNpcData.Worker(1, UUID.randomUUID(), "Resident", "minecraft:overworld", 0);
        worker.hunger = 40;
        worker.thirst = 25;
        worker.energy = 60;
        worker.morale = 55;
        worker.safety = 70;
        return worker;
    }

    @Test void everyNeedHasItsOwnShortLine() {
        List<String> lines = KingdomResidentNeedsView.lines(worker());
        assertEquals(lines.size(), new LinkedHashSet<>(lines).size(), "no line repeats itself");
        for (String line : lines)
            assertTrue(line.length() <= KingdomResidentNeedsView.WIDTH, "the line fits the window: " + line);
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Сытость")));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Жажда")));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Энергия")));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Настроение")));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("Безопасность")));
    }

    @Test void theSummaryNeverPrintsALongLine() {
        String summary = KingdomResidentNeedsView.summary(worker());
        for (String line : summary.split("\n"))
            assertTrue(line.length() <= KingdomResidentNeedsView.WIDTH, "the line fits the window: " + line);
    }

    @Test void aLongWordIsCutInsteadOfOverflowing() {
        String wrapped = KingdomResidentNeedsView.wrap("я".repeat(70), KingdomResidentNeedsView.WIDTH);
        for (String line : wrapped.split("\n"))
            assertTrue(line.length() <= KingdomResidentNeedsView.WIDTH, "the line fits the window: " + line);
    }

    @Test void theTooltipHasNoDuplicateAndNoLongLine() {
        String tooltip = KingdomResidentNeedsView.tooltip(
                "ПОВТОР | ПОВТОР | очень длинный текст который обязан быть перенесён на несколько строк");
        String[] lines = tooltip.split("\n");
        assertEquals(lines.length, new LinkedHashSet<>(List.of(lines)).size(), "no line repeats itself");
        for (String line : lines)
            assertTrue(line.length() <= KingdomResidentNeedsView.WIDTH, "the line fits the window: " + line);
        assertEquals("", KingdomResidentNeedsView.tooltip(null));
    }
}
