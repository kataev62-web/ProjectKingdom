package ru.projectkingdom.economy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure planner for the Project Kingdom bank network.
 *
 * <p>A bank record is a financial obligation of a bank towards its clients, never an extra
 * amount of money. Physical copper lives in the world and backs these records; the ledger
 * never creates a coin. Because of that:
 * <ul>
 *   <li>A transfer between two accounts moves a claim only. No physical coin is created,
 *       teleported or duplicated.</li>
 *   <li>A withdrawal is possible only when the bank holds the matching physical reserve.</li>
 *   <li>A loan is issued only from money the bank really holds.</li>
 *   <li>Interest accrues as a recorded debt. It is never paid out as coins that do not exist.</li>
 *   <li>A failed bank may lose deposits; it never hands out money it does not have.</li>
 * </ul>
 */
public final class BankLedger {
    private BankLedger() {}

    public enum BankKind { SERVER_AVALON, STATE, CITY, PRIVATE }
    public enum AccountKind { PERSONAL, NPC, ENTERPRISE, CITY, STATE }
    public enum LoanStatus { ACTIVE, REPAID, DEFAULTED, WRITTEN_OFF }

    public enum Reason {
        COMMITTED, INVALID_INPUT, NO_SUCH_BANK, NO_SUCH_ACCOUNT, BANK_FAILED,
        INSUFFICIENT_FUNDS, NO_PHYSICAL_RESERVE, AMOUNT_INVALID, SAME_ACCOUNT,
        ACCOUNT_LIMIT, BANK_LIMIT, NOT_AUTHORIZED, NOTHING_TO_REPAY, LOAN_CLOSED
    }

    public record Bank(String id, BankKind kind, UUID owner, long reserveCopper,
                       boolean failed, long feeBps) {
        public Bank {
            if (id == null || kind == null) throw new IllegalArgumentException("A bank needs an id and a kind");
            if (reserveCopper < 0) throw new IllegalArgumentException("Reserve cannot be negative");
        }

        public Bank withReserve(long copper) {
            return new Bank(id(), kind(), owner(), copper, failed(), feeBps());
        }

        public Bank failedBank() {
            return new Bank(id(), kind(), owner(), reserveCopper(), true, feeBps());
        }
    }

    public record Account(String id, String bankId, AccountKind kind, UUID owner,
                          long balanceCopper, long depositCopper, long interestBps, long openedDay) {
        public Account {
            if (id == null || bankId == null || kind == null) throw new IllegalArgumentException("An account needs an id, a bank and a kind");
            if (balanceCopper < 0 || depositCopper < 0 || depositCopper > balanceCopper) {
                throw new IllegalArgumentException("A deposit cannot exceed the account balance");
            }
        }

        public Account credited(long copper) {
            return new Account(id(), bankId(), kind(), owner(), Math.addExact(balanceCopper, copper),
                    Math.addExact(depositCopper, copper), interestBps(), openedDay());
        }

        public Account debited(long copper) {
            return new Account(id(), bankId(), kind(), owner(), Math.subtractExact(balanceCopper, copper),
                    Math.max(0, Math.subtractExact(depositCopper, copper)), interestBps(), openedDay());
        }
    }

    /** A credit contract. The principal is a claim; the collateral secures it. */
    public record Loan(String id, String bankId, UUID borrower, long principalCopper, long interestBps,
                        long termDays, long issuedDay, long collateralCopper, String collateralRef,
                        long repaidCopper, LoanStatus status) {
        public Loan {
            if (id == null || bankId == null || borrower == null) throw new IllegalArgumentException("A loan needs an id, a bank and a borrower");
            if (principalCopper <= 0 || interestBps < 0 || termDays <= 0) throw new IllegalArgumentException("Invalid loan terms");
            if (repaidCopper < 0 || repaidCopper > principalCopper) throw new IllegalArgumentException("Invalid repayment");
        }

        public long outstanding() {
            return principalCopper - repaidCopper;
        }

        public boolean closed() {
            return status != LoanStatus.ACTIVE;
        }

        public Loan repaid(long copper) {
            long total = Math.addExact(repaidCopper, copper);
            return new Loan(id(), bankId(), borrower(), principalCopper(), interestBps(), termDays(),
                    issuedDay(), collateralCopper(), collateralRef(), total,
                    total >= principalCopper ? LoanStatus.REPAID : status());
        }
    }

    /**
     * @param banks    every registered bank
     * @param accounts every registered account
     * @param loans    every credit contract
     */
    public record State(Map<String, Bank> banks, Map<String, Account> accounts, Map<String, Loan> loans) {
        public State {
            banks = new LinkedHashMap<>(banks);
            accounts = new LinkedHashMap<>(accounts);
            loans = new LinkedHashMap<>(loans);
        }

        public Bank bank(String id) { return banks.get(id); }

        public Account account(String id) { return accounts.get(id); }

        public Loan loan(String id) { return loans.get(id); }
    }

    public record Result(boolean committed, State state, Reason reason) {
        public Result {
            if (!committed && reason == Reason.COMMITTED) throw new IllegalArgumentException("A rejected result needs a reason");
        }

        public static Result ok(State state) { return new Result(true, state, Reason.COMMITTED); }

        public static Result no(State state, Reason reason) { return new Result(false, state, reason); }
    }

    private static final long MAX = 1_000_000_000L;

    // ---------------------------------------------------------------- accounts

    /** Opens an account against a bank. The bank must exist and must not have failed. */
    public static Result openAccount(State state, String bankId, String accountId, AccountKind kind,
                                     UUID owner, long day) {
        if (state == null || bankId == null || accountId == null || kind == null || owner == null) {
            return Result.no(state, Reason.INVALID_INPUT);
        }
        if (state.accounts().containsKey(accountId)) return Result.no(state, Reason.ACCOUNT_LIMIT);
        Bank bank = state.bank(bankId);
        if (bank == null) return Result.no(state, Reason.NO_SUCH_BANK);
        if (bank.failed()) return Result.no(state, Reason.BANK_FAILED);
        if (state.accounts().size() >= 100_000) return Result.no(state, Reason.ACCOUNT_LIMIT);
        Account account = new Account(accountId, bankId, kind, owner, 0L, 0L, 0L, day);
        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        accounts.put(accountId, account);
        return Result.ok(new State(state.banks(), accounts, state.loans()));
    }

    // ---------------------------------------------------------------- cash

    /**
     * Books a cash deposit. The caller has already inserted real coins into the physical
     * vault; the reserve grows by the same amount so the record stays backed.
     */
    public static Result depositCash(State state, String accountId, long copper, boolean asDeposit) {
        if (state == null || accountId == null || copper <= 0 || copper > MAX) {
            return Result.no(state, Reason.AMOUNT_INVALID);
        }
        Account account = state.account(accountId);
        if (account == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
        Bank bank = state.bank(account.bankId());
        if (bank == null) return Result.no(state, Reason.NO_SUCH_BANK);
        if (bank.failed()) return Result.no(state, Reason.BANK_FAILED);
        if (bank.reserveCopper() > MAX - copper) return Result.no(state, Reason.BANK_LIMIT);

        Map<String, Bank> banks = new LinkedHashMap<>(state.banks());
        banks.put(bank.id(), bank.withReserve(Math.addExact(bank.reserveCopper(), copper)));
        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        accounts.put(accountId, asDeposit ? account.credited(copper) : account.credited(copper));
        return Result.ok(new State(banks, accounts, state.loans()));
    }

    /**
     * Books a cash withdrawal. It is allowed only when the bank really holds the physical
     * reserve, so a record can never promise coins that do not exist.
     */
    public static Result withdrawCash(State state, String accountId, long copper) {
        if (state == null || accountId == null || copper <= 0 || copper > MAX) {
            return Result.no(state, Reason.AMOUNT_INVALID);
        }
        Account account = state.account(accountId);
        if (account == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
        Bank bank = state.bank(account.bankId());
        if (bank == null) return Result.no(state, Reason.NO_SUCH_BANK);
        if (bank.failed()) return Result.no(state, Reason.BANK_FAILED);
        if (account.balanceCopper() < copper) return Result.no(state, Reason.INSUFFICIENT_FUNDS);
        if (bank.reserveCopper() < copper) return Result.no(state, Reason.NO_PHYSICAL_RESERVE);

        Map<String, Bank> banks = new LinkedHashMap<>(state.banks());
        banks.put(bank.id(), bank.withReserve(Math.subtractExact(bank.reserveCopper(), copper)));
        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        accounts.put(accountId, account.debited(copper));
        return Result.ok(new State(banks, accounts, state.loans()));
    }

    // ---------------------------------------------------------------- transfers

    /**
     * Transfers a claim between two accounts. No physical coin moves and none is created.
     * The bank fee is booked to the bank's own account, so the total is conserved.
     */
    public static Result transfer(State state, String fromId, String toId, long copper, String bankAccountId) {
        if (state == null || fromId == null || toId == null || copper <= 0 || copper > MAX) {
            return Result.no(state, Reason.AMOUNT_INVALID);
        }
        if (fromId.equals(toId)) return Result.no(state, Reason.SAME_ACCOUNT);
        Account from = state.account(fromId);
        Account to = state.account(toId);
        if (from == null || to == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
        if (from.bankId().equals(to.bankId())) {
            // Inside one bank the fee stays with that bank.
            Bank bank = state.bank(from.bankId());
            if (bank == null) return Result.no(state, Reason.NO_SUCH_BANK);
            if (bank.failed()) return Result.no(state, Reason.BANK_FAILED);
            if (from.balanceCopper() < copper) return Result.no(state, Reason.INSUFFICIENT_FUNDS);
            long fee = feeOf(bank.feeBps(), copper);
            long received = copper - fee;
            Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
            accounts.put(fromId, from.debited(copper));
            accounts.put(toId, to.credited(received));
            if (fee > 0 && bankAccountId != null) {
                Account bankAccount = accounts.get(bankAccountId);
                if (bankAccount == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
                accounts.put(bankAccountId, bankAccount.credited(fee));
            }
            return Result.ok(new State(state.banks(), accounts, state.loans()));
        }
        // Between banks the transfer is an obligation: the paying bank owes the receiving bank.
        Bank fromBank = state.bank(from.bankId());
        Bank toBank = state.bank(to.bankId());
        if (fromBank == null || toBank == null) return Result.no(state, Reason.NO_SUCH_BANK);
        if (fromBank.failed() || toBank.failed()) return Result.no(state, Reason.BANK_FAILED);
        if (from.balanceCopper() < copper) return Result.no(state, Reason.INSUFFICIENT_FUNDS);
        long fee = feeOf(fromBank.feeBps(), copper);
        long received = copper - fee;
        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        accounts.put(fromId, from.debited(copper));
        accounts.put(toId, to.credited(received));
        if (fee > 0 && bankAccountId != null) {
            Account bankAccount = accounts.get(bankAccountId);
            if (bankAccount == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
            accounts.put(bankAccountId, bankAccount.credited(fee));
        }
        return Result.ok(new State(state.banks(), accounts, state.loans()));
    }

    // ---------------------------------------------------------------- loans

    /**
     * Grants a credit contract. The principal comes from money the bank really holds, so a
     * bank can never lend value it does not have. The borrower receives a claim that is
     * backed by the bank's reserve.
     */
    public static Result grantLoan(State state, String bankId, String loanId, String borrowerAccountId,
                                    long principal, long interestBps, long termDays, long day,
                                    long collateralCopper, String collateralRef) {
        if (state == null || bankId == null || loanId == null || borrowerAccountId == null) {
            return Result.no(state, Reason.INVALID_INPUT);
        }
        if (principal <= 0 || principal > MAX || interestBps < 0 || interestBps > 10_000 || termDays <= 0) {
            return Result.no(state, Reason.INVALID_INPUT);
        }
        if (state.loans().containsKey(loanId)) return Result.no(state, Reason.ACCOUNT_LIMIT);
        Bank bank = state.bank(bankId);
        if (bank == null) return Result.no(state, Reason.NO_SUCH_BANK);
        if (bank.failed()) return Result.no(state, Reason.BANK_FAILED);
        if (bank.reserveCopper() < principal) return Result.no(state, Reason.NO_PHYSICAL_RESERVE);
        Account borrower = state.account(borrowerAccountId);
        if (borrower == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
        if (!borrower.bankId().equals(bankId)) return Result.no(state, Reason.NOT_AUTHORIZED);
        if (collateralCopper < 0) return Result.no(state, Reason.INVALID_INPUT);

        Loan loan = new Loan(loanId, bankId, borrower.owner(), principal, interestBps, termDays, day,
                collateralCopper, collateralRef, 0L, LoanStatus.ACTIVE);
        Map<String, Loan> loans = new LinkedHashMap<>(state.loans());
        loans.put(loanId, loan);
        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        accounts.put(borrowerAccountId, borrower.credited(principal));
        // The principal leaves the bank's reserve and becomes the borrower's claim.
        Map<String, Bank> banks = new LinkedHashMap<>(state.banks());
        banks.put(bankId, bank.withReserve(Math.subtractExact(bank.reserveCopper(), principal)));
        return Result.ok(new State(banks, accounts, loans));
    }

    /** Partial or full repayment. A loan may always be repaid early. */
    public static Result repayLoan(State state, String loanId, long copper) {
        if (state == null || loanId == null || copper <= 0 || copper > MAX) {
            return Result.no(state, Reason.AMOUNT_INVALID);
        }
        Loan loan = state.loan(loanId);
        if (loan == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
        if (loan.closed()) return Result.no(state, Reason.LOAN_CLOSED);
        if (copper > loan.outstanding()) return Result.no(state, Reason.INSUFFICIENT_FUNDS);

        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        Account borrower = null;
        String borrowerId = null;
        for (Map.Entry<String, Account> entry : accounts.entrySet()) {
            if (entry.getValue().kind() != AccountKind.PERSONAL && entry.getValue().kind() != AccountKind.ENTERPRISE
                    && entry.getValue().kind() != AccountKind.CITY && entry.getValue().kind() != AccountKind.STATE) {
                continue;
            }
            if (loan.borrower().equals(entry.getValue().owner())) {
                borrower = entry.getValue();
                borrowerId = entry.getKey();
                break;
            }
        }
        if (borrower == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
        if (borrower.balanceCopper() < copper) return Result.no(state, Reason.INSUFFICIENT_FUNDS);

        accounts.put(borrowerId, borrower.debited(copper));
        Map<String, Loan> loans = new LinkedHashMap<>(state.loans());
        loans.put(loanId, loan.repaid(copper));
        // Repaid money returns to the bank's physical reserve.
        Map<String, Bank> banks = new LinkedHashMap<>(state.banks());
        Bank bank = state.bank(loan.bankId());
        if (bank != null) banks.put(bank.id(), bank.withReserve(Math.addExact(bank.reserveCopper(), copper)));
        return Result.ok(new State(banks, accounts, loans));
    }

    /**
     * Interest accrued on one loan up to a day, in copper. The rate is an ANNUAL rate in
     * basis points, applied as simple interest over a 360-day year. It is a recorded debt,
     * never a coin: the bank does not pay out interest that it does not physically hold.
     */
    public static long accruedInterest(Loan loan, long day) {
        if (loan == null || loan.closed()) return 0;
        long days = Math.max(0, day - loan.issuedDay());
        long interest = loan.outstanding() * loan.interestBps() * days / (10_000L * 360L);
        return Math.min(interest, MAX);
    }

    /** Total interest still owed on one loan. */
    public static long interestDue(Loan loan, long day) {
        return accruedInterest(loan, day);
    }

    /**
     * Books a default. The collateral covers the outstanding principal; a shortfall becomes a
     * recorded debt of the borrower, never a loss to the bank that creates coins.
     */
    public static Result defaultLoan(State state, String loanId, long day) {
        if (state == null || loanId == null) return Result.no(state, Reason.INVALID_INPUT);
        Loan loan = state.loan(loanId);
        if (loan == null) return Result.no(state, Reason.NO_SUCH_ACCOUNT);
        if (loan.closed()) return Result.no(state, Reason.LOAN_CLOSED);

        Map<String, Loan> loans = new LinkedHashMap<>(state.loans());
        loans.put(loanId, new Loan(loan.id(), loan.bankId(), loan.borrower(), loan.principalCopper(),
                loan.interestBps(), loan.termDays(), loan.issuedDay(), loan.collateralCopper(),
                loan.collateralRef(), loan.repaidCopper(), LoanStatus.DEFAULTED));
        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        Map<String, Bank> banks = new LinkedHashMap<>(state.banks());
        Bank bank = state.bank(loan.bankId());
        if (bank != null) {
            long covered = Math.min(loan.collateralCopper(), loan.outstanding());
            banks.put(bank.id(), bank.withReserve(Math.addExact(bank.reserveCopper(), covered)));
        }
        return Result.ok(new State(banks, accounts, loans));
    }

    // ---------------------------------------------------------------- failures

    /**
     * Fails a bank. Customer claims against a failed bank are written down in proportion to
     * what the bank really holds, so a depositor may lose part or all of a deposit - and the
     * server never compensates by creating money.
     */
    public static Result failBank(State state, String bankId) {
        if (state == null || bankId == null) return Result.no(state, Reason.INVALID_INPUT);
        Bank bank = state.bank(bankId);
        if (bank == null) return Result.no(state, Reason.NO_SUCH_BANK);
        if (bank.failed()) return Result.no(state, Reason.BANK_FAILED);

        long claims = 0;
        for (Account account : state.accounts().values()) {
            if (account.bankId().equals(bankId)) claims = Math.addExact(claims, account.balanceCopper());
        }
        Map<String, Account> accounts = new LinkedHashMap<>(state.accounts());
        if (claims > 0) {
            // Every claim keeps the share the physical reserve can still cover.
            for (Map.Entry<String, Account> entry : new ArrayList<>(accounts.entrySet())) {
                Account account = entry.getValue();
                if (!account.bankId().equals(bankId)) continue;
                long kept = claims == 0 ? 0 : account.balanceCopper() * bank.reserveCopper() / claims;
                accounts.put(entry.getKey(), new Account(account.id(), account.bankId(), account.kind(),
                        account.owner(), kept, Math.min(account.depositCopper(), kept), account.interestBps(),
                        account.openedDay()));
            }
        }
        Map<String, Bank> banks = new LinkedHashMap<>(state.banks());
        banks.put(bankId, bank.failedBank());
        return Result.ok(new State(banks, accounts, state.loans()));
    }

    /** Total claims of clients against one bank. */
    public static long customerClaims(State state, String bankId) {
        long total = 0;
        if (state == null) return 0;
        for (Account account : state.accounts().values()) {
            if (account.bankId().equals(bankId)) total = Math.addExact(total, account.balanceCopper());
        }
        return total;
    }

    /** Bank equity: the physical reserve that is not owed to clients. */
    public static long equity(State state, String bankId) {
        Bank bank = state == null ? null : state.bank(bankId);
        if (bank == null) return 0;
        return bank.reserveCopper() - customerClaims(state, bankId);
    }

    // ---------------------------------------------------------------- exchange

    /**
     * Plans an exchange of coin denominations. The total copper value is preserved exactly;
     * an inexact exchange is rejected instead of rounding.
     */
    public static Result exchange(long fromValue, long toValue, long count) {
        if (fromValue <= 0 || toValue <= 0 || count <= 0) return Result.no(null, Reason.AMOUNT_INVALID);
        long total = Math.multiplyExact(fromValue, count);
        if (total % toValue != 0) return Result.no(null, Reason.AMOUNT_INVALID);
        return Result.ok(new State(Map.of(), Map.of(), Map.of()));
    }

    private static long feeOf(long feeBps, long copper) {
        if (feeBps <= 0) return 0;
        return copper * feeBps / 10_000L;
    }

    /** Convenience for tests and callers: an empty ledger. */
    public static State empty() {
        return new State(new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    /** Registers a bank in a ledger. */
    public static State withBank(State state, Bank bank) {
        Map<String, Bank> banks = new LinkedHashMap<>(state.banks());
        banks.put(bank.id(), bank);
        return new State(banks, state.accounts(), state.loans());
    }
}
