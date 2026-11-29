package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.projectkingdom.economy.BankLedger;

/**
 * The old city bank and the bank network must describe the same copper once.
 *
 * <p>A deposit may have exactly one claim and one reserve. The treasury of a city is a
 * different claim of the same vault and therefore a separate bank record.
 */
final class BankBridgeTest {

    private static final UUID TOWN = UUID.nameUUIDFromBytes("town".getBytes());
    private static final UUID MAYOR = UUID.nameUUIDFromBytes("mayor".getBytes());
    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());
    private static final UUID FIRM = UUID.nameUUIDFromBytes("firm".getBytes());

    @Test void aDepositHasOneClaimAndOneReserve() {
        BankLedger.State state = BankLedger.empty();
        state = KingdomBankBridge.withCity(state, TOWN, MAYOR, 1000L, 0L, 0L);
        state = KingdomBankBridge.withPersonal(state, TOWN, ALICE, 1000L, 1000L);

        assertEquals(1000L, state.bank(KingdomBankBridge.bankId(TOWN)).reserveCopper());
        assertEquals(1000L, BankLedger.customerClaims(state, KingdomBankBridge.bankId(TOWN)));
        assertEquals(0L, BankLedger.equity(state, KingdomBankBridge.bankId(TOWN)));
    }

    @Test void theTreasuryOfTheCityIsADifferentClaimOfTheSameVault() {
        BankLedger.State state = BankLedger.empty();
        state = KingdomBankBridge.withCity(state, TOWN, MAYOR, 1000L, 400L, 400L);
        state = KingdomBankBridge.withPersonal(state, TOWN, ALICE, 1000L, 1000L);

        // The deposits and the money of the city never share one claim.
        assertEquals(1000L, BankLedger.customerClaims(state, KingdomBankBridge.bankId(TOWN)));
        assertEquals(400L, BankLedger.customerClaims(state, KingdomBankBridge.treasuryBankId(TOWN)));
        // Both reserves together are the copper of the vault.
        assertEquals(1400L, state.bank(KingdomBankBridge.bankId(TOWN)).reserveCopper()
                + state.bank(KingdomBankBridge.treasuryBankId(TOWN)).reserveCopper());
    }

    @Test void theSpendableMoneyOfTheCityIsTheSmallerOfTheTwoReserves() {
        BankLedger.State state = BankLedger.empty();
        // The city recorded more than the administration confirmed.
        state = KingdomBankBridge.withCity(state, TOWN, MAYOR, 0L, 400L, 900L);

        BankLedger.Account treasury = state.account(KingdomBankBridge.treasuryAccountId(TOWN));
        assertNotNull(treasury);
        assertEquals(400L, treasury.balanceCopper());
    }

    @Test void theReserveOfTheBankComesFromTheAdministrationData() {
        BankLedger.State state = BankLedger.empty();
        state = KingdomBankBridge.withCity(state, TOWN, MAYOR, 0L, 0L, 0L);
        // The administration confirmed less than the claim that was written before.
        state = KingdomBankBridge.withPersonal(state, TOWN, ALICE, 500L, 0L);

        // The bridge never invents a reserve: it writes the one it was given.
        assertEquals(0L, state.bank(KingdomBankBridge.bankId(TOWN)).reserveCopper());
        assertEquals(500L, BankLedger.customerClaims(state, KingdomBankBridge.bankId(TOWN)));
    }

    @Test void anEnterpriseKeepsItsOwnCash() {
        BankLedger.State state = BankLedger.empty();
        state = KingdomBankBridge.withEnterprise(state, FIRM, MAYOR, 750L);

        assertEquals(750L, state.bank(KingdomBankBridge.enterpriseBankId(FIRM)).reserveCopper());
        assertEquals(750L, BankLedger.customerClaims(state, KingdomBankBridge.enterpriseBankId(FIRM)));
        assertEquals(0L, BankLedger.equity(state, KingdomBankBridge.enterpriseBankId(FIRM)));
    }

    @Test void aBalanceThatWasWrittenTwiceStaysOneClaim() {
        BankLedger.State state = BankLedger.empty();
        state = KingdomBankBridge.withCity(state, TOWN, MAYOR, 1000L, 0L, 0L);
        state = KingdomBankBridge.withPersonal(state, TOWN, ALICE, 1000L, 1000L);
        // The same operation repeated must not create a second claim.
        state = KingdomBankBridge.withPersonal(state, TOWN, ALICE, 1000L, 1000L);

        int personal = 0;
        for (var account : state.accounts().values())
            if (account.kind() == BankLedger.AccountKind.PERSONAL) personal++;
        assertEquals(1, personal, "у клиента должен быть ровно один счёт");
        assertEquals(1000L, BankLedger.customerClaims(state, KingdomBankBridge.bankId(TOWN)));
    }
}
