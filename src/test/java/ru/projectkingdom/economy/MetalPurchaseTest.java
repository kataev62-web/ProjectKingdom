package ru.projectkingdom.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The mint buys real metal and never creates money for it (§4). */
final class MetalPurchaseTest {

    @Test void thePurchaseTakesTheMetalAndPaysThePlannedAmount() {
        MetalPurchase.Plan plan = MetalPurchase.plan(10L, 4L, 25L, 1_000L);
        assertTrue(plan.committed());
        assertEquals(4L, plan.ingots());
        assertEquals(25L, plan.pricePerIngot());
        assertEquals(100L, plan.paymentCopper());
        assertEquals(MetalPurchase.Reason.OK, plan.reason());
    }

    @Test void aPriceOfZeroDisablesThePurchase() {
        MetalPurchase.Plan plan = MetalPurchase.plan(10L, 4L, 0L, 1_000L);
        assertFalse(plan.committed());
        assertEquals(MetalPurchase.Reason.NO_PRICE, plan.reason());
        assertEquals(0L, plan.paymentCopper());
    }

    @Test void theSellerMustReallyHoldTheMetal() {
        MetalPurchase.Plan plan = MetalPurchase.plan(3L, 4L, 25L, 1_000L);
        assertFalse(plan.committed());
        assertEquals(MetalPurchase.Reason.NO_METAL, plan.reason());
    }

    @Test void theTreasuryMustReallyHoldThePayment() {
        MetalPurchase.Plan plan = MetalPurchase.plan(10L, 4L, 25L, 99L);
        assertFalse(plan.committed());
        assertEquals(MetalPurchase.Reason.NO_FUNDS, plan.reason());
        assertEquals(0L, plan.paymentCopper());
    }

    @Test void thePurchaseIsNeverPartial() {
        // The seller has enough metal, but the treasury can only pay for two of the four ingots.
        MetalPurchase.Plan plan = MetalPurchase.plan(10L, 4L, 25L, 50L);
        assertFalse(plan.committed());
        assertEquals(MetalPurchase.Reason.NO_FUNDS, plan.reason());
    }

    @Test void hugeAmountsAreRefusedInsteadOfOverflowing() {
        MetalPurchase.Plan plan = MetalPurchase.plan(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE);
        assertFalse(plan.committed());
        assertEquals(MetalPurchase.Reason.TOO_MUCH, plan.reason());
    }
}
