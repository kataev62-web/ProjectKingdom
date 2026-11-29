package ru.projectkingdom.npc;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import ru.projectkingdom.administration.KingdomAdministrationData;
import ru.projectkingdom.economy.BankLedger;

/**
 * The one ledger that joins the city bank that already existed with the bank network of §6
 * and §8.
 *
 * <p>Every deposited copper has exactly one record. The coins stay in the vault of the city
 * bank, the network keeps the claim of the client. The reserve of a city bank in the network
 * is the reserve of the administration data and nothing else, so a sum over the banks and a
 * sum over the accounts never describe the same money twice.
 *
 * <p>The treasury of a city is a separate bank record on purpose. The coins of the treasury
 * and the coins of the depositors live in the same chest, but they are different claims, and
 * the old code already keeps their reserves apart.
 *
 * <p>The enterprises and the mint of Avalon are mirrored here as well. Their money never
 * moves through the network: the network only records what those systems already own.
 */
public final class KingdomBankBridge {
    private KingdomBankBridge() {}

    /** The bank of the mint of Avalon and of the sovereign. */
    public static final String SOVEREIGN_BANK = "avalon";

    /** The network id of the bank of a city. */
    public static String bankId(UUID town) {
        return "city:" + town;
    }

    /** The network id of the bank of the treasury of a city. */
    public static String treasuryBankId(UUID town) {
        return "city:" + town + ":treasury";
    }

    /** The network id of the account of the treasury of a city. */
    public static String treasuryAccountId(UUID town) {
        return "city:" + town + ":treasury:account";
    }

    /** The network id of the personal account of a client in a city bank. */
    public static String accountId(UUID town, UUID owner) {
        return "city:" + town + ":" + owner;
    }

    // ---------------------------------------------------------------- pure state

    /**
     * Registers the bank of a city and the bank of its treasury.
     *
     * @param reserve         the reserve of the depositors: the money the bank owes them
     * @param treasuryReserve the reserve of the treasury of the city
     * @param treasuryBalance the spendable amount of the treasury of the city
     */
    public static BankLedger.State withCity(BankLedger.State state, UUID town, UUID mayor,
                                            long reserve, long treasuryReserve, long treasuryBalance) {
        Map<String, BankLedger.Bank> banks = new LinkedHashMap<>(state.banks());
        Map<String, BankLedger.Account> accounts = new LinkedHashMap<>(state.accounts());

        String bank = bankId(town);
        BankLedger.Bank previous = state.bank(bank);
        banks.put(bank, new BankLedger.Bank(bank, BankLedger.BankKind.CITY, mayor,
                Math.max(0, reserve), previous != null && previous.failed(), 0L));

        String treasury = treasuryBankId(town);
        BankLedger.Bank treasuryPrevious = state.bank(treasury);
        banks.put(treasury, new BankLedger.Bank(treasury, BankLedger.BankKind.CITY, mayor,
                Math.max(0, treasuryReserve), treasuryPrevious != null && treasuryPrevious.failed(), 0L));

        String account = treasuryAccountId(town);
        BankLedger.Account old = state.account(account);
        long balance = Math.max(0, Math.min(treasuryBalance, treasuryReserve));
        accounts.put(account, new BankLedger.Account(account, treasury, BankLedger.AccountKind.CITY,
                town, balance, 0L, 0L, old == null ? 0L : old.openedDay()));
        return new BankLedger.State(banks, accounts, state.loans());
    }

    /**
     * Writes the claim of a client of a city bank.
     *
     * <p>The reserve of the bank is written from the administration data, so the network can
     * never promise more than the city really holds.
     */
    public static BankLedger.State withPersonal(BankLedger.State state, UUID town, UUID owner,
                                                 long balance, long reserve) {
        Map<String, BankLedger.Bank> banks = new LinkedHashMap<>(state.banks());
        Map<String, BankLedger.Account> accounts = new LinkedHashMap<>(state.accounts());

        String bank = bankId(town);
        BankLedger.Bank previous = state.bank(bank);
        banks.put(bank, new BankLedger.Bank(bank, BankLedger.BankKind.CITY,
                previous == null ? null : previous.owner(), Math.max(0, reserve),
                previous != null && previous.failed(), previous == null ? 0L : previous.feeBps()));

        String id = accountId(town, owner);
        BankLedger.Account old = state.account(id);
        long value = Math.max(0, balance);
        accounts.put(id, new BankLedger.Account(id, bank, BankLedger.AccountKind.PERSONAL, owner,
                value, 0L, old == null ? 0L : old.interestBps(), old == null ? 0L : old.openedDay()));
        return new BankLedger.State(banks, accounts, state.loans());
    }

    /**
     * Writes a claim of a client of a private bank, used by the enterprises.
     *
     * <p>The money of an enterprise stays in its own cash box: the network only remembers
     * what the enterprise already owns.
     */
    public static BankLedger.State withEnterprise(BankLedger.State state, UUID enterprise, UUID owner,
                                                   long cash) {
        Map<String, BankLedger.Bank> banks = new LinkedHashMap<>(state.banks());
        Map<String, BankLedger.Account> accounts = new LinkedHashMap<>(state.accounts());

        String bank = enterpriseBankId(enterprise);
        BankLedger.Bank previous = state.bank(bank);
        banks.put(bank, new BankLedger.Bank(bank, BankLedger.BankKind.PRIVATE, owner,
                Math.max(0, cash), previous != null && previous.failed(), 0L));

        String id = enterpriseAccountId(enterprise);
        BankLedger.Account old = state.account(id);
        accounts.put(id, new BankLedger.Account(id, bank, BankLedger.AccountKind.ENTERPRISE,
                enterprise, Math.max(0, cash), 0L, old == null ? 0L : old.interestBps(),
                old == null ? 0L : old.openedDay()));
        return new BankLedger.State(banks, accounts, state.loans());
    }

    /** The network id of the bank of an enterprise. */
    public static String enterpriseBankId(UUID enterprise) {
        return "enterprise:" + enterprise;
    }

    /** The network id of the account of an enterprise. */
    public static String enterpriseAccountId(UUID enterprise) {
        return "enterprise:" + enterprise + ":account";
    }

    // ---------------------------------------------------------------- server side

    /** The claim of a client in the network, or -1 when the client has no account yet. */
    public static long personalBalance(MinecraftServer server, UUID owner) {
        if (server == null || owner == null) return -1L;
        BankLedger.Account account = KingdomBankNetwork.get(server).personalAccount(owner);
        return account == null ? -1L : account.balanceCopper();
    }

    /** Registers the bank of a city and the bank of its treasury in the network. */
    public static boolean ensureCity(MinecraftServer server, UUID town) {
        if (server == null || town == null) return false;
        var civics = KingdomCivicsData.get(server);
        var city = civics.townById(town);
        var admin = KingdomAdministrationData.get(server);
        var network = KingdomBankNetwork.get(server);
        long treasury = city == null ? 0L : city.treasury();
        applyIfChanged(network, withCity(network.state(), town, city == null ? null : city.mayor(),
                admin.bankReserve(town), admin.treasuryReserve(town), treasury));
        return true;
    }

    /**
     * Writes the network state only when it really changed.
     *
     * <p>The maintenance runs every few seconds. Without this check every tick would mark
     * the world dirty and the server would save it again and again.
     */
    private static void applyIfChanged(KingdomBankNetwork network, BankLedger.State next) {
        BankLedger.State current = network.state();
        if (current.banks().equals(next.banks()) && current.accounts().equals(next.accounts())
                && current.loans().equals(next.loans())) return;
        network.apply(next);
    }

    /**
     * Writes the claim of a client of a city bank.
     *
     * <p>This is the single place where the balance of a client changes. The old city bank
     * calls it after every physical operation, so both systems always show the same number.
     */
    public static boolean setPersonal(MinecraftServer server, UUID town, UUID owner, long balance) {
        if (server == null || town == null || owner == null || balance < 0) return false;
        var admin = KingdomAdministrationData.get(server);
        var network = KingdomBankNetwork.get(server);
        ensureCity(server, town);
        applyIfChanged(network, withPersonal(network.state(), town, owner, balance, admin.bankReserve(town)));
        return true;
    }

    /** Mirrors the cash of the enterprises into the network. */
    public static void syncEnterprises(MinecraftServer server) {
        if (server == null) return;
        var data = KingdomEnterpriseData.get(server);
        var network = KingdomBankNetwork.get(server);
        BankLedger.State state = network.state();
        boolean changed = false;
        for (var firm : data.all()) {
            BankLedger.State next = withEnterprise(state, firm.id(), firm.owner(), firm.cash());
            if (!next.accounts().equals(state.accounts()) || !next.banks().equals(state.banks())) {
                state = next;
                changed = true;
            }
        }
        if (changed) applyIfChanged(network, state);
    }

    /**
     * Mirrors the real coins of the mint of Avalon into the network.
     *
     * <p>The sovereign holds the coins it minted, it does not owe them to anybody, so the
     * whole reserve is the equity of the bank.
     */
    public static void syncSovereign(MinecraftServer server) {
        if (server == null) return;
        var network = KingdomBankNetwork.get(server);
        BankLedger.State state = network.state();
        long reserve = sovereignReserve(server);
        BankLedger.Bank previous = state.bank(SOVEREIGN_BANK);
        Map<String, BankLedger.Bank> banks = new LinkedHashMap<>(state.banks());
        banks.put(SOVEREIGN_BANK, new BankLedger.Bank(SOVEREIGN_BANK,
                BankLedger.BankKind.SERVER_AVALON, null, reserve,
                previous != null && previous.failed(), previous == null ? 0L : previous.feeBps()));
        state = new BankLedger.State(banks, state.accounts(), state.loans());
        applyIfChanged(network, state);
    }

    /** The real coins the mint of Avalon holds right now. */
    public static long sovereignReserve(MinecraftServer server) {
        if (server == null) return 0L;
        Container treasury = mintTreasury(server);
        if (treasury == null) return 0L;
        long value = KingdomPhysicalCash.value(treasury);
        return value < 0 ? 0L : value;
    }

    /** The container the mint of Avalon mints into. */
    public static Container mintTreasury(MinecraftServer server) {
        if (server == null) return null;
        var data = KingdomMintData.get(server);
        String location = data.treasuryLocation();
        if (location == null || location.isEmpty()) return null;
        String dimension = KingdomMintData.parseDimension(location);
        var pos = KingdomMintData.parsePos(location);
        if (dimension == null || pos == null) return null;
        for (var level : server.getAllLevels()) {
            if (!level.dimension().location().toString().equals(dimension)) continue;
            if (!level.hasChunkAt(pos)) return null;
            return KingdomContainerAccess.resolve(level, pos);
        }
        return null;
    }

    // ---------------------------------------------------------------- migration

    /**
     * Moves the balances of the old city bank into the network.
     *
     * <p>Only balances that are backed by real coins in the vault of the city are moved. The
     * rest stays in the old store, where the manager can still reconcile it, so no promise
     * is ever backed by coins that do not exist.
     *
     * <p>The move is idempotent: an imported balance is no longer in the old store, and the
     * old store keeps only what still has to be reconciled.
     *
     * @return the number of imported balances
     */
    public static int importLegacy(MinecraftServer server) {
        if (server == null) return 0;
        var legacy = KingdomBankData.get(server);
        var admin = KingdomAdministrationData.get(server);
        var network = KingdomBankNetwork.get(server);
        int imported = 0;
        for (var entry : new java.util.ArrayList<>(legacy.pendingBalances().entrySet())) {
            long amount = entry.getValue();
            if (amount <= 0) continue;
            UUID owner = entry.getKey();
            UUID town = legacy.homeBank(owner);
            if (town == null) continue;
            if (network.personalAccount(owner) != null) {
                // Already in the network: the old record is only a leftover.
                legacy.clearPendingBalance(owner);
                continue;
            }
            if (!isCovered(server, town)) continue;
            ensureCity(server, town);
            applyIfChanged(network, withPersonal(network.state(), town, owner, amount, admin.bankReserve(town)));
            legacy.clearPendingBalance(owner);
            imported++;
        }
        return imported;
    }

    /**
     * The coins of the vault of a city cover everything the city promised.
     *
     * <p>Only a loaded vault can be checked. A vault that is not loaded is never treated as
     * covered, so an import never happens on a guess.
     */
    public static boolean isCovered(MinecraftServer server, UUID town) {
        if (server == null || town == null) return false;
        var admin = KingdomAdministrationData.get(server);
        long reserve = admin.bankReserve(town);
        long treasury = admin.treasuryReserve(town);
        long proceeds = admin.heldExpansionProceeds(town);
        if (reserve <= 0) return false;
        if (reserve > Long.MAX_VALUE - treasury) return false;
        Container vault = KingdomPhysicalCash.townVault(server, town,
                ru.projectkingdom.administration.AdministrativeBindingRole.BANK_VAULT);
        if (vault == null) return false;
        long physical = KingdomPhysicalCash.value(vault);
        if (physical < 0) return false;
        return physical >= reserve + treasury + proceeds;
    }
}
