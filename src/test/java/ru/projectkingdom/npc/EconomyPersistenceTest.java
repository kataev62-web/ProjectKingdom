package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.economy.BankLedger;
import ru.projectkingdom.economy.MoneyDenomination;

/** The new economy state must survive a restart and must never create money. */
final class EconomyPersistenceTest {

    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());
    private static final UUID BOB = UUID.nameUUIDFromBytes("bob".getBytes());

    @Test void theMintJournalSurvivesARestart() {
        KingdomMintData data = new KingdomMintData();
        data.setCoinsPerIngot(KingdomMintData.Metal.SILVER, 250L);
        data.setDailyCap(5_000L);
        data.beginDay(12L);

        Map<KingdomMintData.Metal, Long> ingots = new LinkedHashMap<>();
        ingots.put(KingdomMintData.Metal.SILVER, 2L);
        Map<MoneyDenomination, Long> coins = new EnumMap<>(MoneyDenomination.class);
        coins.put(MoneyDenomination.SILVER, 500L);
        data.record(12L, ALICE, ingots, coins, 50_000L);

        CompoundTag saved = data.save(new CompoundTag());
        KingdomMintData restored = KingdomMintData.load(saved);

        assertEquals(250L, restored.coinsPerIngot(KingdomMintData.Metal.SILVER));
        assertEquals(5_000L, restored.dailyCap());
        assertEquals(50_000L, restored.mintedToday());
        assertEquals(50_000L, restored.totalMintedValue());
        assertEquals(2L, restored.totalConsumedIngots());
        assertEquals(1, restored.journal().size());
        assertEquals(ALICE, restored.journal().get(0).operator());
        assertEquals(500L, restored.journal().get(0).mintedCoins().get(MoneyDenomination.SILVER));
    }

    @Test void theMintStatisticsNeedNoWorldScan() {
        KingdomMintData data = new KingdomMintData();
        data.beginDay(3L);
        Map<MoneyDenomination, Long> coins = new EnumMap<>(MoneyDenomination.class);
        coins.put(MoneyDenomination.COPPER, 100L);
        data.record(3L, ALICE, Map.of(), coins, 100L);

        assertEquals(100L, data.mintedTodayByDenomination().get(MoneyDenomination.COPPER));
        assertEquals(100L, data.totalMintedValue());
    }

    @Test void theMintDayRollsOverWithoutLosingHistory() {
        KingdomMintData data = new KingdomMintData();
        data.beginDay(1L);
        Map<MoneyDenomination, Long> coins = new EnumMap<>(MoneyDenomination.class);
        coins.put(MoneyDenomination.COPPER, 100L);
        data.record(1L, ALICE, Map.of(), coins, 100L);

        data.beginDay(2L);
        assertEquals(0L, data.mintedToday());
        // The journal still holds the emission of the previous day.
        assertEquals(1, data.journal().size());
        assertEquals(1L, data.journal().get(0).day());
    }

    @Test void theBankNetworkSurvivesARestart() {
        KingdomBankNetwork network = new KingdomBankNetwork();
        network.registerBank("avalon", BankLedger.BankKind.SERVER_AVALON, null, 0L, 100L);
        network.run(state -> BankLedger.openAccount(state, "avalon", "alice",
                BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        network.run(state -> BankLedger.depositCash(state, "alice", 900L, true));

        CompoundTag saved = network.save(new CompoundTag());
        KingdomBankNetwork restored = KingdomBankNetwork.load(saved);

        assertEquals(1, restored.banks().size());
        assertEquals(1, restored.accounts().size());
        assertEquals(900L, restored.accounts().get("alice").balanceCopper());
        assertEquals(900L, restored.bank("avalon").reserveCopper());
        assertEquals(900L, restored.totalReserves());
        assertEquals(900L, restored.totalClaims());
    }

    @Test void aRejectedOperationChangesNothing() {
        KingdomBankNetwork network = new KingdomBankNetwork();
        network.registerBank("avalon", BankLedger.BankKind.SERVER_AVALON, null, 0L, 0L);
        network.run(state -> BankLedger.openAccount(state, "avalon", "alice",
                BankLedger.AccountKind.PERSONAL, ALICE, 0L));

        BankLedger.Result refused = network.run(state ->
                BankLedger.withdrawCash(state, "alice", 100L));
        assertFalse(refused.committed());
        assertEquals(0L, network.accounts().get("alice").balanceCopper());
        assertEquals(0L, network.bank("avalon").reserveCopper());
    }

    @Test void theDenominationLadderIsTheTaskLadder() {
        assertEquals(1L, MoneyDenomination.COPPER.copperValue());
        assertEquals(100L, MoneyDenomination.SILVER.copperValue());
        assertEquals(100L * 100L, MoneyDenomination.GOLD.copperValue());
    }

    @Test void theEnterpriseTierLimitsSurviveARestart() {
        KingdomEnterpriseTierData data = new KingdomEnterpriseTierData();
        data.setLimits(ru.projectkingdom.enterprise.EnterpriseTier.MEDIUM,
                new KingdomEnterpriseTierData.Limits(9, 25, 60, 9, 3));
        data.setRequirements(ru.projectkingdom.enterprise.EnterpriseTier.LARGE,
                new KingdomEnterpriseTierData.Requirements(400, 12, 5));

        CompoundTag saved = data.save(new CompoundTag());
        KingdomEnterpriseTierData restored = KingdomEnterpriseTierData.load(saved);

        assertEquals(9, restored.limitsOf(ru.projectkingdom.enterprise.EnterpriseTier.MEDIUM).workplaces());
        assertEquals(25, restored.limitsOf(ru.projectkingdom.enterprise.EnterpriseTier.MEDIUM).workZoneRadius());
        // An enterprise without its own level still starts small.
        assertEquals(ru.projectkingdom.enterprise.EnterpriseTier.SMALL, restored.tierOf(ALICE));
        assertEquals(4, restored.limitsOf(ALICE).workplaces());
        assertEquals(400, restored.requirementsFor(ru.projectkingdom.enterprise.EnterpriseTier.LARGE).interiorArea());
        assertEquals(12, restored.requirementsFor(ru.projectkingdom.enterprise.EnterpriseTier.LARGE).equipment());
    }

    @Test void anEnterpriseStartsSmall() {
        KingdomEnterpriseTierData data = new KingdomEnterpriseTierData();
        assertEquals(ru.projectkingdom.enterprise.EnterpriseTier.SMALL, data.tierOf(ALICE));
        assertEquals(ru.projectkingdom.enterprise.EnterpriseTier.MEDIUM,
                ru.projectkingdom.enterprise.EnterpriseTier.SMALL.next());
        assertNull(ru.projectkingdom.enterprise.EnterpriseTier.LARGE.next());
    }

    @Test void anUnappointedManagerHasNoRights() {
        KingdomEnterpriseManagerData data = new KingdomEnterpriseManagerData();
        // Without a server the appointment cannot be validated, so nothing is stored.
        assertFalse(data.appoint(null, ALICE, BOB, null));
        assertNull(data.managerOf(BOB));
    }

    @Test void thePurchasePriceAndThePurchaseJournalSurviveARestart() {
        KingdomMintData data = new KingdomMintData();
        data.setPurchasePrice(KingdomMintData.Metal.GOLD, 500L);
        data.beginDay(4L);
        data.recordPurchase(4L, ALICE, KingdomMintData.Metal.GOLD, 3L, 1_500L, "Кузнец");

        CompoundTag saved = data.save(new CompoundTag());
        KingdomMintData restored = KingdomMintData.load(saved);

        assertEquals(500L, restored.purchasePrice(KingdomMintData.Metal.GOLD));
        // The price of a metal that was never configured stays disabled.
        assertEquals(0L, restored.purchasePrice(KingdomMintData.Metal.COPPER));
        assertEquals(1, restored.purchases().size());
        assertEquals(KingdomMintData.Metal.GOLD, restored.purchases().get(0).metal());
        assertEquals(3L, restored.purchases().get(0).ingots());
        assertEquals(1_500L, restored.purchases().get(0).paidCopper());
        assertEquals("Кузнец", restored.purchases().get(0).seller());
        assertEquals(3L, restored.totalPurchasedIngots());
        assertEquals(1_500L, restored.totalPurchasedCopper());
    }

    @Test void thePurchaseJournalStaysBounded() {
        KingdomMintData data = new KingdomMintData();
        for (int i = 0; i < 600; i++) {
            data.recordPurchase(i, ALICE, KingdomMintData.Metal.COPPER, 1L, 1L, "player");
        }
        assertTrue(data.purchases().size() <= 512);
    }
}
