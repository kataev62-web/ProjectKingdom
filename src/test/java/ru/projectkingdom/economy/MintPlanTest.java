package ru.projectkingdom.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The mint is the only money source: it must never create a coin without real metal. */
final class MintPlanTest {

    private static Map<String, MintPlan.MetalRecipe> recipes(int copperBatch, int silverBatch, int goldBatch) {
        Map<String, MintPlan.MetalRecipe> recipes = new LinkedHashMap<>();
        if (copperBatch > 0) {
            recipes.put("copper", new MintPlan.MetalRecipe(Map.of(MoneyDenomination.COPPER, (long) copperBatch)));
        }
        if (silverBatch > 0) {
            recipes.put("silver", new MintPlan.MetalRecipe(Map.of(MoneyDenomination.SILVER, (long) silverBatch)));
        }
        if (goldBatch > 0) {
            recipes.put("gold", new MintPlan.MetalRecipe(Map.of(MoneyDenomination.GOLD, (long) goldBatch)));
        }
        return recipes;
    }

    @Test void noMetalMeansNoCoins() {
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 0L), recipes(100, 0, 0), 100_000L, 0L);
        assertFalse(result.committed());
        assertEquals(MintPlan.Reason.NO_METAL, result.reason());
        assertEquals(0L, result.mintedValueCopper());
    }

    @Test void wholeIngotsAreConsumedAndWholeBatchesAreMinted() {
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 3L), recipes(100, 0, 0), 100_000L, 0L);
        assertTrue(result.committed());
        // 3 ingots x 100 coins per ingot.
        assertEquals(300L, result.coins(MoneyDenomination.COPPER));
        assertEquals(3L, result.consumedIngots().get("copper"));
        assertEquals(300L, result.mintedValueCopper());
    }

    @Test void dailyCapIsNeverExceeded() {
        // One ingot mints 100 copper coins worth 100 copper; a cap of 250 allows two batches only.
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 10L), recipes(100, 0, 0), 250L, 0L);
        assertTrue(result.committed());
        assertEquals(200L, result.coins(MoneyDenomination.COPPER));
        assertTrue(result.mintedValueCopper() <= 250L);
        assertEquals(2L, result.consumedIngots().get("copper"));
    }

    @Test void capCountsTheValueAlreadyMintedToday() {
        // 250 cap, 200 already minted: only 50 copper of room is left, and a whole batch
        // of 100 copper coins does not fit into it.
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 10L), recipes(100, 0, 0), 250L, 200L);
        assertFalse(result.committed());
        assertEquals(MintPlan.Reason.CAP_EXCEEDED, result.reason());
        assertEquals(0L, result.mintedValueCopper());
    }

    @Test void theRemainingCapOfTheDayIsUsable() {
        // 250 cap with 100 already minted leaves room for exactly one batch.
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 10L), recipes(100, 0, 0), 250L, 100L);
        assertTrue(result.committed());
        assertEquals(100L, result.coins(MoneyDenomination.COPPER));
        assertEquals(100L, result.mintedValueCopper());
    }

    @Test void anExhaustedCapIsRejected() {
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 10L), recipes(100, 0, 0), 250L, 250L);
        assertFalse(result.committed());
        assertEquals(MintPlan.Reason.CAP_EXCEEDED, result.reason());
    }

    @Test void aZeroCapMeansNoMintingAtAll() {
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 10L), recipes(100, 0, 0), 0L, 0L);
        assertFalse(result.committed());
        assertEquals(MintPlan.Reason.CAP_EXCEEDED, result.reason());
    }

    @Test void everyMetalMintsItsOwnDenomination() {
        MintPlan.Result result = MintPlan.plan(
                Map.of("copper", 1L, "silver", 1L, "gold", 1L),
                recipes(100, 100, 100), 2_000_000L, 0L);
        assertTrue(result.committed());
        assertEquals(100L, result.coins(MoneyDenomination.COPPER));
        assertEquals(100L, result.coins(MoneyDenomination.SILVER));
        assertEquals(100L, result.coins(MoneyDenomination.GOLD));
        assertEquals(100L + 100L * 100L + 100L * 10_000L, result.mintedValueCopper());
    }

    @Test void theCapStopsTheLargestDenominationFirst() {
        // Only 10 100 copper coins fit, so a gold coin would break the cap.
        MintPlan.Result result = MintPlan.plan(
                Map.of("copper", 1L, "silver", 1L, "gold", 1L),
                recipes(100, 100, 100), 10_100L, 0L);
        assertTrue(result.committed());
        assertEquals(100L, result.coins(MoneyDenomination.COPPER));
        assertEquals(100L, result.coins(MoneyDenomination.SILVER));
        assertEquals(0L, result.coins(MoneyDenomination.GOLD));
        assertTrue(result.mintedValueCopper() <= 10_100L);
    }

    @Test void smallerDenominationsAreSpentBeforeLargerOnes() {
        // A cap that fits 150 copper must not produce a silver coin while copper would fit.
        MintPlan.Result result = MintPlan.plan(
                Map.of("copper", 1L, "silver", 1L), recipes(100, 100, 0), 150L, 0L);
        assertTrue(result.committed());
        assertEquals(100L, result.coins(MoneyDenomination.COPPER));
        assertEquals(0L, result.coins(MoneyDenomination.SILVER));
    }

    @Test void invalidInputIsRejected() {
        assertFalse(MintPlan.plan(null, recipes(1, 0, 0), 10L, 0L).committed());
        assertFalse(MintPlan.plan(Map.of("copper", -1L), recipes(1, 0, 0), 10L, 0L).committed());
        assertFalse(MintPlan.plan(Map.of("copper", 1L), recipes(1, 0, 0), -1L, 0L).committed());
        assertFalse(MintPlan.plan(Map.of("copper", 1L), recipes(1, 0, 0), 10L, -1L).committed());
    }

    @Test void aRecipeNeedsNonNegativeCounts() {
        EnumMap<MoneyDenomination, Long> broken = new EnumMap<>(MoneyDenomination.class);
        broken.put(MoneyDenomination.COPPER, -1L);
        assertNotNull(assertRejectsBadRecipe(broken));
    }

    private static Object assertRejectsBadRecipe(Map<MoneyDenomination, Long> broken) {
        try {
            new MintPlan.MetalRecipe(broken);
            return null;
        } catch (IllegalArgumentException expected) {
            return expected;
        }
    }

    @Test void aRecipeWithoutCoinsMintsNothing() {
        MintPlan.Result result = MintPlan.plan(Map.of("copper", 5L),
                Map.of("copper", new MintPlan.MetalRecipe(Map.of())), 100_000L, 0L);
        assertFalse(result.committed());
        assertEquals(MintPlan.Reason.NO_METAL, result.reason());
    }

    @Test void aRejectedPlanNeverReportsMintedCoins() {
        MintPlan.Result result = MintPlan.plan(Map.of(), recipes(100, 0, 0), 100_000L, 0L);
        assertFalse(result.committed());
        assertNotNull(result.mintedCoins());
        assertEquals(0L, result.mintedValueCopper());
        assertTrue(result.consumedIngots().isEmpty());
    }
}
