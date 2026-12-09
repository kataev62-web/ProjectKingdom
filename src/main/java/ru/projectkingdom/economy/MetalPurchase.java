package ru.projectkingdom.economy;

/**
 * The mint buys real metal from players and enterprises (§4).
 *
 * <p>The purchase never creates money: the mint pays out of its real treasury and only takes
 * metal that is physically present. A price of zero means the administration has not enabled
 * the purchase of that metal yet, so nothing can be bought by accident.
 *
 * <p>The plan is decided before a single item moves. A purchase is never partial: either the
 * whole requested amount of metal is bought and paid for, or nothing changes at all.
 */
public final class MetalPurchase {
    private MetalPurchase() {}

    public enum Reason {
        /** The purchase can be executed. */
        OK,
        /** The administration has not set a purchase price for this metal. */
        NO_PRICE,
        /** The seller does not hold the requested amount of metal. */
        NO_METAL,
        /** The mint treasury cannot pay for the whole purchase. */
        NO_FUNDS,
        /** The amounts are too large to be handled. */
        TOO_MUCH
    }

    /** The decided purchase: how many ingots are bought and how much copper is paid. */
    public record Plan(boolean committed, long ingots, long pricePerIngot, long paymentCopper, Reason reason) {
        public Plan {
            if (committed && reason != Reason.OK) committed = false;
        }
    }

    /**
     * Decides one purchase.
     *
     * @param availableIngots ingots of the metal physically present at the seller
     * @param wantedIngots    ingots the administration wants to buy
     * @param pricePerIngot   copper the mint pays for one ingot
     * @param treasuryCopper  copper value physically present in the mint treasury
     */
    public static Plan plan(long availableIngots, long wantedIngots, long pricePerIngot, long treasuryCopper) {
        if (pricePerIngot <= 0) return new Plan(false, 0L, pricePerIngot, 0L, Reason.NO_PRICE);
        if (wantedIngots <= 0) return new Plan(false, 0L, pricePerIngot, 0L, Reason.NO_METAL);
        if (availableIngots < wantedIngots) return new Plan(false, 0L, pricePerIngot, 0L, Reason.NO_METAL);
        long payment;
        try {
            payment = Math.multiplyExact(wantedIngots, pricePerIngot);
        } catch (ArithmeticException overflow) {
            return new Plan(false, 0L, pricePerIngot, 0L, Reason.TOO_MUCH);
        }
        if (payment > treasuryCopper) return new Plan(false, 0L, pricePerIngot, 0L, Reason.NO_FUNDS);
        return new Plan(true, wantedIngots, pricePerIngot, payment, Reason.OK);
    }
}
