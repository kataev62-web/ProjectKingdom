package ru.projectkingdom.npc;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import ru.projectkingdom.economy.BankLedger;
import ru.projectkingdom.economy.MoneyDenomination;

/**
 * Persistent bank network state (В§6, В§8, В§22).
 *
 * <p>The ledger itself is pure logic; this class only stores it and survives a restart.
 * Bank records are obligations of a bank towards its clients. The physical coins stay in
 * the world and back these records; nothing here creates a coin.
 */
public final class KingdomBankNetwork extends SavedData {
    private static final String KEY = "kingdom_bank_network_v1";
    private final Map<String, BankLedger.Bank> banks = new LinkedHashMap<>();
    private final Map<String, BankLedger.Account> accounts = new LinkedHashMap<>();
    private final Map<String, BankLedger.Loan> loans = new LinkedHashMap<>();
    /** The personal account of a client, by owner. Rebuilt on every change. */
    private final Map<UUID, String> personalIndex = new LinkedHashMap<>();
    /** The journal of the bank operations: loans, repayments, failures and exchanges. */
    private final ArrayDeque<String> operations = new ArrayDeque<>();

    public KingdomBankNetwork() {}

    public static KingdomBankNetwork get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomBankNetwork::load, KingdomBankNetwork::new, KEY);
    }

    /** The current ledger state. */
    public BankLedger.State state() {
        return new BankLedger.State(banks, accounts, loans);
    }

    /** Stores a new ledger state. */
    public void apply(BankLedger.State state) {
        if (state == null) return;
        banks.clear();
        banks.putAll(state.banks());
        accounts.clear();
        accounts.putAll(state.accounts());
        loans.clear();
        loans.putAll(state.loans());
        rebuildIndex();
        setDirty();
    }

    /** Rebuilds the lookup of personal accounts after a change. */
    private void rebuildIndex() {
        personalIndex.clear();
        for (BankLedger.Account account : accounts.values()) {
            if (account.kind() != BankLedger.AccountKind.PERSONAL) continue;
            if (account.owner() == null) continue;
            personalIndex.put(account.owner(), account.id());
        }
    }

    /** The personal account of a client, or null when the client has none. */
    public BankLedger.Account personalAccount(UUID owner) {
        if (owner == null) return null;
        String id = personalIndex.get(owner);
        return id == null ? null : accounts.get(id);
    }

    /** Transfers one real bank claim to an heir while preserving its backed balance and terms. */
    public boolean inheritPersonalAccount(UUID deceased, UUID heir) {
        if (!canInheritPersonalAccount(deceased, heir)) return false;
        BankLedger.Account from = personalAccount(deceased);
        if (from == null) return true;
        String id = from.id().replace(deceased.toString(), heir.toString());
        if (accounts.containsKey(id)) id = "inheritance:" + heir;
        if (accounts.containsKey(id)) return false;
        accounts.remove(from.id());
        accounts.put(id, new BankLedger.Account(id, from.bankId(), from.kind(), heir,
                from.balanceCopper(), from.depositCopper(), from.interestBps(), from.openedDay()));
        rebuildIndex();
        recordOperation("Наследование личного банковского счёта " + deceased + " → " + heir + "; остаток " + from.balanceCopper());
        setDirty();
        return true;
    }

    public boolean canInheritPersonalAccount(UUID deceased, UUID heir) {
        if (deceased == null || heir == null || deceased.equals(heir)) return false;
        return personalAccount(deceased) == null || personalAccount(heir) == null;
    }

    /** Runs one ledger operation and stores the result only when it committed. */
    public BankLedger.Result run(java.util.function.Function<BankLedger.State, BankLedger.Result> operation) {
        BankLedger.Result result = operation.apply(state());
        if (result.committed()) apply(result.state());
        return result;
    }

    /**
     * Writes one line into the persistent journal of the bank network.
     *
     * <p>Every credit, repayment, failure and exchange of the banks ends up here, so the
     * administration can always reconstruct what happened with the money of Avalon.
     */
    public void recordOperation(String line) {
        if (line == null || line.isBlank()) return;
        String safe = line.replaceAll("[\\r\\n\\t]", " ");
        if (safe.length() > 220) safe = safe.substring(0, 220);
        while (operations.size() >= 256) operations.removeFirst();
        operations.addLast(System.currentTimeMillis() + " " + safe);
        setDirty();
    }

    /** The last lines of the journal of the bank network. */
    public java.util.List<String> operations(int limit) {
        int count = Math.max(0, Math.min(50, limit));
        var lines = new java.util.ArrayList<>(operations);
        return java.util.List.copyOf(lines.subList(Math.max(0, lines.size() - count), lines.size()));
    }

    /** Registers a bank with a physical reserve. */    public boolean registerBank(String id, BankLedger.BankKind kind, UUID owner, long reserveCopper, long feeBps) {
        if (id == null || id.isBlank() || kind == null || reserveCopper < 0 || feeBps < 0) return false;
        banks.put(id, new BankLedger.Bank(id, kind, owner, reserveCopper, false, feeBps));
        setDirty();
        return true;
    }

    public BankLedger.Bank bank(String id) {
        return banks.get(id);
    }

    public Map<String, BankLedger.Bank> banks() {
        return java.util.Collections.unmodifiableMap(banks);
    }

    public Map<String, BankLedger.Account> accounts() {
        return java.util.Collections.unmodifiableMap(accounts);
    }

    public Map<String, BankLedger.Loan> loans() {
        return java.util.Collections.unmodifiableMap(loans);
    }

    /** Administrative statistics of money circulation without scanning the world. */
    public long totalReserves() {
        long total = 0;
        for (BankLedger.Bank bank : banks.values()) total = Math.addExact(total, bank.reserveCopper());
        return total;
    }

    public long totalClaims() {
        long total = 0;
        for (BankLedger.Account account : accounts.values()) total = Math.addExact(total, account.balanceCopper());
        return total;
    }

    public long totalOutstandingLoans() {
        long total = 0;
        for (BankLedger.Loan loan : loans.values()) total = Math.addExact(total, loan.outstanding());
        return total;
    }

    static KingdomBankNetwork load(CompoundTag root) {
        KingdomBankNetwork data = new KingdomBankNetwork();
        for (Tag tag : root.getList("Banks", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) tag;
            String id = entry.getString("Id");
            if (id.isEmpty()) continue;
            BankLedger.BankKind kind;
            try {
                kind = BankLedger.BankKind.valueOf(entry.getString("Kind"));
            } catch (IllegalArgumentException unknown) {
                continue;
            }
            UUID owner = entry.hasUUID("Owner") ? entry.getUUID("Owner") : null;
            data.banks.put(id, new BankLedger.Bank(id, kind, owner, Math.max(0, entry.getLong("Reserve")),
                    entry.getBoolean("Failed"), Math.max(0, entry.getLong("FeeBps"))));
        }
        for (Tag tag : root.getList("Accounts", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) tag;
            String id = entry.getString("Id");
            String bankId = entry.getString("Bank");
            if (id.isEmpty() || bankId.isEmpty() || !entry.hasUUID("Owner")) continue;
            BankLedger.AccountKind kind;
            try {
                kind = BankLedger.AccountKind.valueOf(entry.getString("Kind"));
            } catch (IllegalArgumentException unknown) {
                continue;
            }
            long balance = Math.max(0, entry.getLong("Balance"));
            long deposit = Math.min(balance, Math.max(0, entry.getLong("Deposit")));
            data.accounts.put(id, new BankLedger.Account(id, bankId, kind, entry.getUUID("Owner"),
                    balance, deposit, Math.max(0, entry.getLong("InterestBps")), Math.max(0, entry.getLong("OpenedDay"))));
        }
        for (Tag tag : root.getList("Loans", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) tag;
            String id = entry.getString("Id");
            String bankId = entry.getString("Bank");
            if (id.isEmpty() || bankId.isEmpty() || !entry.hasUUID("Borrower")) continue;
            long principal = entry.getLong("Principal");
            if (principal <= 0) continue;
            BankLedger.LoanStatus status;
            try {
                status = BankLedger.LoanStatus.valueOf(entry.getString("Status"));
            } catch (IllegalArgumentException unknown) {
                status = BankLedger.LoanStatus.ACTIVE;
            }
            long repaid = Math.min(principal, Math.max(0, entry.getLong("Repaid")));
            data.loans.put(id, new BankLedger.Loan(id, bankId, entry.getUUID("Borrower"), principal,
                    Math.max(0, entry.getLong("InterestBps")), Math.max(1, entry.getLong("TermDays")),
                    Math.max(0, entry.getLong("IssuedDay")), Math.max(0, entry.getLong("Collateral")),
                    entry.getString("CollateralRef"), repaid, status));
        }
        data.rebuildIndex();
        for (Tag tag : root.getList("Operations", Tag.TAG_STRING)) {
            String line = tag.getAsString();
            if (line != null && !line.isBlank()) data.operations.addLast(line);
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        ListTag bankList = new ListTag();
        for (BankLedger.Bank bank : banks.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("Id", bank.id());
            tag.putString("Kind", bank.kind().name());
            if (bank.owner() != null) tag.putUUID("Owner", bank.owner());
            tag.putLong("Reserve", bank.reserveCopper());
            tag.putBoolean("Failed", bank.failed());
            tag.putLong("FeeBps", bank.feeBps());
            bankList.add(tag);
        }
        root.put("Banks", bankList);

        ListTag accountList = new ListTag();
        for (BankLedger.Account account : accounts.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("Id", account.id());
            tag.putString("Bank", account.bankId());
            tag.putString("Kind", account.kind().name());
            tag.putUUID("Owner", account.owner());
            tag.putLong("Balance", account.balanceCopper());
            tag.putLong("Deposit", account.depositCopper());
            tag.putLong("InterestBps", account.interestBps());
            tag.putLong("OpenedDay", account.openedDay());
            accountList.add(tag);
        }
        root.put("Accounts", accountList);

        ListTag loanList = new ListTag();
        for (BankLedger.Loan loan : loans.values()) {
            CompoundTag tag = new CompoundTag();
            tag.putString("Id", loan.id());
            tag.putString("Bank", loan.bankId());
            tag.putUUID("Borrower", loan.borrower());
            tag.putLong("Principal", loan.principalCopper());
            tag.putLong("InterestBps", loan.interestBps());
            tag.putLong("TermDays", loan.termDays());
            tag.putLong("IssuedDay", loan.issuedDay());
            tag.putLong("Collateral", loan.collateralCopper());
            tag.putString("CollateralRef", loan.collateralRef() == null ? "" : loan.collateralRef());
            tag.putLong("Repaid", loan.repaidCopper());
            tag.putString("Status", loan.status().name());
            loanList.add(tag);
        }
        root.put("Loans", loanList);

        ListTag operationList = new ListTag();
        for (String line : operations) operationList.add(net.minecraft.nbt.StringTag.valueOf(line));
        root.put("Operations", operationList);
        return root;
    }

    /** The denominations the treasury accepts. Kept next to the network for the admin report. */
    public static String denominations() {
        StringBuilder builder = new StringBuilder();
        for (MoneyDenomination denomination : MoneyDenomination.values()) {
            if (builder.length() > 0) builder.append(", ");
            builder.append(denomination.name().toLowerCase(java.util.Locale.ROOT))
                    .append('=').append(denomination.copperValue());
        }
        return builder.toString();
    }
}
