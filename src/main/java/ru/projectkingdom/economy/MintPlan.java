package ru.projectkingdom.economy;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Pure preflight for one server mint operation.
 *
 * <p>This is the ONLY place in Project Kingdom where new coins may be created. Every other
 * subsystem moves existing value. The mint is the single exception the task allows: it burns
 * real metal and mints real coins, and only when an administrator has configured a recipe and
 * an emission volume.
 *
 * <p>Physical rules enforced here:
 * <ul>
 *   <li>Whole ingots are consumed. A partially used ingot never exists, so the number of minted
 *       coins of one denomination is always a whole multiple of that metal's batch size.</li>
 *   <li>The daily emission cap is respected in copper value and is never exceeded.</li>
 *   <li>No input metal means no output coins. Nothing is ever created from nothing.</li>
 * </ul>
 */
public final class MintPlan {
    private MintPlan() {}

    public enum Reason { COMMITTED, INVALID_INPUT, NO_METAL, CAP_EXCEEDED, OVERFLOW }

    /** How many coins of each denomination one ingot of one metal produces. */
    public record MetalRecipe(Map<MoneyDenomination, Long> coinsPerIngot) {
        public MetalRecipe {
            EnumMap<MoneyDenomination, Long> copy = new EnumMap<>(MoneyDenomination.class);
            if (coinsPerIngot != null) {
                for (Map.Entry<MoneyDenomination, Long> entry : coinsPerIngot.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null || entry.getValue() < 0) {
                        throw new IllegalArgumentException("A mint recipe needs non-negative coin counts");
                    }
                    copy.put(entry.getKey(), entry.getValue());
                }
            }
            coinsPerIngot = java.util.Collections.unmodifiableMap(copy);
        }

        public long batch(MoneyDenomination denomination) {
            return coinsPerIngot.getOrDefault(denomination, 0L);
        }
    }

    /**
     * @param consumedIngots real ingots burnt, per metal id
     * @param mintedCoins coins created, per denomination
     */
    public record Result(boolean committed, Map<String, Long> consumedIngots,
                         Map<MoneyDenomination, Long> mintedCoins, long mintedValueCopper, Reason reason) {
        public Result {
            consumedIngots = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(consumedIngots));
            EnumMap<MoneyDenomination, Long> copy = new EnumMap<>(MoneyDenomination.class);
            copy.putAll(mintedCoins);
            mintedCoins = java.util.Collections.unmodifiableMap(copy);
        }

        public long coins(MoneyDenomination denomination) {
            return mintedCoins.getOrDefault(denomination, 0L);
        }
    }

    /**
     * Plans one mint run.
     *
     * @param availableIngots real ingots on hand, per metal id ({@code tfc:ingot/<metal>})
     * @param recipes         mint recipe per metal id
     * @param dailyCap        maximum copper value the administration allows per day; 0 means no minting
     * @param mintedToday     copper value already minted on the current day
     */
    public static Result plan(Map<String, Long> availableIngots,
                               Map<String, MetalRecipe> recipes,
                               long dailyCap,
                               long mintedToday) {
        if (availableIngots == null || recipes == null || dailyCap < 0 || mintedToday < 0) {
            return rejected(Reason.INVALID_INPUT);
        }
        for (Long value : availableIngots.values()) {
            if (value == null || value < 0) return rejected(Reason.INVALID_INPUT);
        }
        if (dailyCap == 0) return rejected(Reason.CAP_EXCEEDED);

        long remainingCap;
        try {
            remainingCap = Math.subtractExact(dailyCap, mintedToday);
        } catch (ArithmeticException overflow) {
            return rejected(Reason.OVERFLOW);
        }
        if (remainingCap <= 0) return rejected(Reason.CAP_EXCEEDED);

        LinkedHashMap<String, Long> consumed = new LinkedHashMap<>();
        EnumMap<MoneyDenomination, Long> minted = new EnumMap<>(MoneyDenomination.class);
        long mintedValue = 0;
        boolean metalPresent = false;

        // Lowest denomination first: the cap is then spent as precisely as the batches allow
        // and no larger coin is produced while a smaller one could still fit.
        for (MoneyDenomination denomination : ASCENDING) {
            for (Map.Entry<String, MetalRecipe> entry : recipes.entrySet()) {
                String metal = entry.getKey();
                long batch = entry.getValue().batch(denomination);
                if (batch <= 0) continue;
                long ingots = availableIngots.getOrDefault(metal, 0L);
                if (ingots <= 0) continue;
                metalPresent = true;

                long maxCoins;
                try {
                    maxCoins = Math.multiplyExact(ingots, batch);
                } catch (ArithmeticException overflow) {
                    return rejected(Reason.OVERFLOW);
                }
                if (maxCoins <= 0) continue;

                long capCoins = remainingCap / denomination.copperValue();
                if (capCoins <= 0) continue;

                // Only whole batches: an ingot is consumed completely or not at all.
                long batches = Math.min(maxCoins / batch, capCoins / batch);
                if (batches <= 0) continue;

                long coins = batches * batch;
                long usedIngots = batches;
                long value;
                try {
                    value = Math.multiplyExact(coins, denomination.copperValue());
                    consumed.merge(metal, usedIngots, (a, b) -> Math.addExact(a, b));
                    minted.merge(denomination, coins, (a, b) -> Math.addExact(a, b));
                    mintedValue = Math.addExact(mintedValue, value);
                    remainingCap -= value;
                } catch (ArithmeticException overflow) {
                    return rejected(Reason.OVERFLOW);
                }
            }
        }
        if (mintedValue <= 0) {
            // Metal without a coin means the administration cap blocked the batch.
            return rejected(metalPresent ? Reason.CAP_EXCEEDED : Reason.NO_METAL);
        }
        return new Result(true, consumed, minted, mintedValue, Reason.COMMITTED);
    }

    /** Ascending copper value: copper, silver, gold. */
    private static final MoneyDenomination[] ASCENDING = MoneyDenomination.values();

    private static Result rejected(Reason reason) {
        return new Result(false, Map.of(), Map.of(), 0L, reason);
    }
}
