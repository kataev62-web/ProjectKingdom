package ru.projectkingdom.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Bank records are obligations, never extra money: every operation must stay backed. */
final class BankLedgerTest {

    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());
    private static final UUID BOB = UUID.nameUUIDFromBytes("bob".getBytes());

    private static BankLedger.State ledgerWithAvalon(long reserve) {
        BankLedger.State state = BankLedger.empty();
        state = BankLedger.withBank(state, new BankLedger.Bank(
                "avalon", BankLedger.BankKind.SERVER_AVALON, null, reserve, false, 0L));
        return state;
    }

    @Test void aCashDepositRaisesTheReserveAndTheClaimTogether() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 500L, true));

        assertEquals(500L, state.account("alice").balanceCopper());
        assertEquals(500L, state.bank("avalon").reserveCopper());
        assertEquals(500L, BankLedger.customerClaims(state, "avalon"));
    }

    @Test void aWithdrawalNeedsBothAClaimAndAPhysicalReserve() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 500L, false));

        // The claim exists but the bank holds no coins: the withdrawal must fail.
        Map<String, BankLedger.Bank> banks = new java.util.LinkedHashMap<>(state.banks());
        banks.put("avalon", state.bank("avalon").withReserve(0L));
        BankLedger.State starved = new BankLedger.State(banks, state.accounts(), state.loans());
        BankLedger.Result refused = BankLedger.withdrawCash(starved, "alice", 500L);
        assertFalse(refused.committed());
        assertEquals(BankLedger.Reason.NO_PHYSICAL_RESERVE, refused.reason());
    }

    @Test void aWithdrawalThatIsBackedReducesClaimAndReserveTogether() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 500L, false));
        state = accept(BankLedger.withdrawCash(state, "alice", 200L));

        assertEquals(300L, state.account("alice").balanceCopper());
        assertEquals(300L, state.bank("avalon").reserveCopper());
    }

    @Test void aTransferMovesAClaimAndCreatesNoMoney() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.openAccount(state, "avalon", "bob", BankLedger.AccountKind.PERSONAL, BOB, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 1000L, false));

        long totalBefore = totalClaims(state);
        long reserveBefore = state.bank("avalon").reserveCopper();

        state = accept(BankLedger.transfer(state, "alice", "bob", 400L, null));

        assertEquals(600L, state.account("alice").balanceCopper());
        assertEquals(400L, state.account("bob").balanceCopper());
        assertEquals(totalBefore, totalClaims(state));
        // A transfer is an obligation: no physical coin moved.
        assertEquals(reserveBefore, state.bank("avalon").reserveCopper());
    }

    @Test void aTransferCannotOverdrawTheSender() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.openAccount(state, "avalon", "bob", BankLedger.AccountKind.PERSONAL, BOB, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 100L, false));

        BankLedger.Result refused = BankLedger.transfer(state, "alice", "bob", 400L, null);
        assertFalse(refused.committed());
        assertEquals(BankLedger.Reason.INSUFFICIENT_FUNDS, refused.reason());
    }

    @Test void aBankFeeIsBookedToTheBankItselfAndCreatesNothing() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.openAccount(state, "avalon", "bob", BankLedger.AccountKind.PERSONAL, BOB, 0L));
        state = accept(BankLedger.openAccount(state, "avalon", "bank", BankLedger.AccountKind.CITY, ALICE, 0L));
        Map<String, BankLedger.Bank> banks = new java.util.LinkedHashMap<>(state.banks());
        banks.put("avalon", new BankLedger.Bank("avalon", BankLedger.BankKind.SERVER_AVALON, null, 0L, false, 100L));
        state = new BankLedger.State(banks, state.accounts(), state.loans());
        state = accept(BankLedger.depositCash(state, "alice", 1000L, false));

        long before = totalClaims(state);
        state = accept(BankLedger.transfer(state, "alice", "bob", 400L, "bank"));

        assertEquals(396L, state.account("bob").balanceCopper());
        assertEquals(4L, state.account("bank").balanceCopper());
        assertEquals(before, totalClaims(state));
    }

    @Test void aLoanIsIssuedOnlyFromMoneyTheBankReallyHolds() {
        BankLedger.State state = ledgerWithAvalon(100L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));

        BankLedger.Result refused = BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                500L, 1200L, 30L, 10L, 0L, null);
        assertFalse(refused.committed());
        assertEquals(BankLedger.Reason.NO_PHYSICAL_RESERVE, refused.reason());
    }

    @Test void aLoanHandsOutRealCoinsAndCreatesNoClaim() {
        BankLedger.State state = ledgerWithAvalon(1000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));

        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                500L, 1200L, 30L, 10L, 200L, "lease-7"));

        // The borrower receives real coins, not a promise: the claim does not grow.
        assertEquals(0L, state.account("alice").balanceCopper());
        // The coins left the reserve of the bank.
        assertEquals(500L, state.bank("avalon").reserveCopper());
        assertEquals(500L, state.loan("loan-1").outstanding());
        assertEquals(200L, state.loan("loan-1").collateralCopper());
    }

    @Test void aBankCannotLendTheSameCoinsTwice() {
        BankLedger.State state = ledgerWithAvalon(1000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.openAccount(state, "avalon", "bob", BankLedger.AccountKind.PERSONAL, BOB, 0L));
        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                800L, 1000L, 30L, 0L, 0L, null));

        assertEquals(200L, BankLedger.availableForLoan(state, "avalon"));
        // The rest of the reserve is already lent out and may not be lent again.
        BankLedger.Result refused = BankLedger.grantLoan(state, "avalon", "loan-2", "bob",
                400L, 1000L, 30L, 0L, 0L, null);
        assertFalse(refused.committed());
        assertEquals(BankLedger.Reason.NO_PHYSICAL_RESERVE, refused.reason());
    }

    @Test void interestAccruesAsARecordedDebtAndNeverAsCoins() {
        BankLedger.State state = ledgerWithAvalon(10_000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                10_000L, 1200L, 30L, 0L, 0L, null));

        long interest = BankLedger.interestDue(state.loan("loan-1"), 30L);
        // 10000 copper at 12% a year over 30 days of a 360-day year.
        assertEquals(100L, interest);
        // The bank reserve is untouched: interest is a claim, not a coin.
        assertEquals(0L, state.bank("avalon").reserveCopper());
    }

    @Test void aPartialRepaymentReturnsMoneyToTheReserve() {
        BankLedger.State state = ledgerWithAvalon(1000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                500L, 1000L, 30L, 0L, 0L, null));

        state = accept(BankLedger.repayLoan(state, "loan-1", 200L));

        // The repayment came from the purse of the borrower, so the claim did not change.
        assertEquals(0L, state.account("alice").balanceCopper());
        assertEquals(300L, state.loan("loan-1").outstanding());
        // 1000 reserve - 500 lent + 200 repaid.
        assertEquals(700L, state.bank("avalon").reserveCopper());
    }

    @Test void aFullRepaymentClosesTheContract() {
        BankLedger.State state = ledgerWithAvalon(1000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                500L, 1000L, 30L, 0L, 0L, null));
        state = accept(BankLedger.repayLoan(state, "loan-1", 500L));

        assertEquals(BankLedger.LoanStatus.REPAID, state.loan("loan-1").status());
        assertEquals(0L, state.loan("loan-1").outstanding());
        assertEquals(0L, state.account("alice").balanceCopper());
        // The whole principal is back in the physical reserve.
        assertEquals(1000L, state.bank("avalon").reserveCopper());
    }

    @Test void aClosedLoanCannotBeRepaidAgain() {
        BankLedger.State state = ledgerWithAvalon(1000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                500L, 1000L, 30L, 0L, 0L, null));
        state = accept(BankLedger.repayLoan(state, "loan-1", 500L));

        BankLedger.Result again = BankLedger.repayLoan(state, "loan-1", 100L);
        assertFalse(again.committed());
        assertEquals(BankLedger.Reason.LOAN_CLOSED, again.reason());
    }

    @Test void aDefaultSeizesTheCollateralIntoTheBankReserve() {
        BankLedger.State state = ledgerWithAvalon(1000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                500L, 1000L, 30L, 0L, 300L, "lease-7"));

        state = accept(BankLedger.defaultLoan(state, "loan-1", 40L));

        assertEquals(BankLedger.LoanStatus.DEFAULTED, state.loan("loan-1").status());
        // 1000 reserve - 500 lent + 300 seized collateral.
        assertEquals(800L, state.bank("avalon").reserveCopper());
    }

    @Test void aFailedBankWritesDownDepositsInsteadOfPayingOutMoney() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.openAccount(state, "avalon", "bob", BankLedger.AccountKind.PERSONAL, BOB, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 600L, true));
        state = accept(BankLedger.depositCash(state, "bob", 400L, true));

        state = accept(BankLedger.failBank(state, "avalon"));

        // The bank still holds 1000 of the 1000 claimed copper, so nothing is lost.
        assertEquals(600L, state.account("alice").balanceCopper());
        assertEquals(400L, state.account("bob").balanceCopper());
        assertTrue(state.bank("avalon").failed());
    }

    @Test void aFailedBankWithTooLittleReserveLosesDepositsPartially() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.openAccount(state, "avalon", "bob", BankLedger.AccountKind.PERSONAL, BOB, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 1200L, true));
        state = accept(BankLedger.depositCash(state, "bob", 300L, true));
        // The bank lends out money it deposited: the claims now exceed the physical reserve.
        state = accept(BankLedger.grantLoan(state, "avalon", "loan-1", "alice",
                750L, 1000L, 30L, 0L, 0L, null));
        assertEquals(750L, state.bank("avalon").reserveCopper());

        state = accept(BankLedger.failBank(state, "avalon"));

        // Claims of 1500 are covered by 750 of real copper, so deposits are written down.
        assertEquals(600L, state.account("alice").balanceCopper());
        assertEquals(150L, state.account("bob").balanceCopper());
        // The written-down claims never exceed what the bank physically holds.
        assertEquals(750L, totalClaims(state));
    }

    @Test void aFailedBankPaysOutNothing() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.failBank(state, "avalon"));

        BankLedger.Result refused = BankLedger.withdrawCash(state, "alice", 10L);
        assertFalse(refused.committed());
        assertEquals(BankLedger.Reason.BANK_FAILED, refused.reason());
    }

    @Test void aDenominationExchangePreservesTheTotalValue() {
        BankLedger.Result ok = BankLedger.exchange(1L, 100L, 100L);
        assertTrue(ok.committed());
        // An inexact exchange is refused instead of rounding.
        BankLedger.Result refused = BankLedger.exchange(1L, 100L, 150L);
        assertFalse(refused.committed());
        assertEquals(BankLedger.Reason.AMOUNT_INVALID, refused.reason());
    }

    @Test void anAccountCannotBeOpenedTwice() {
        BankLedger.State state = ledgerWithAvalon(0L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        BankLedger.Result again = BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L);
        assertFalse(again.committed());
        assertEquals(BankLedger.Reason.ACCOUNT_LIMIT, again.reason());
    }

    @Test void equityIsTheReserveThatIsNotOwedToClients() {
        BankLedger.State state = ledgerWithAvalon(1000L);
        state = accept(BankLedger.openAccount(state, "avalon", "alice", BankLedger.AccountKind.PERSONAL, ALICE, 0L));
        state = accept(BankLedger.depositCash(state, "alice", 400L, false));
        // The deposit raises the reserve and the claim together, so the equity is unchanged.
        assertEquals(1000L, BankLedger.equity(state, "avalon"));
    }

    private static long totalClaims(BankLedger.State state) {
        long total = 0;
        for (BankLedger.Account account : state.accounts().values()) total += account.balanceCopper();
        return total;
    }

    private static BankLedger.State accept(BankLedger.Result result) {
        assertTrue(result.committed(), "expected a committed ledger operation but got " + result.reason());
        return result.state();
    }
}
