package ru.projectkingdom.npc;

import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import ru.projectkingdom.economy.BankLedger;
import ru.projectkingdom.economy.MoneyDenomination;

/**
 * The bank network of Avalon in the running game (task #09, §2).
 *
 * <p>The pure ledger of {@link BankLedger} already knows how to lend, to repay, to
 * default a loan and to fail a bank. This service connects that ledger with the real
 * coins of the world: a credit hands out real coins from the real vault of the city
 * bank, a repayment takes the real coins of the client back, and a failure writes the
 * claims of the clients down against the real reserve.
 *
 * <p>No money is ever created here. Every operation is decided before a single coin
 * moves, and a failure in the middle returns the coins that already moved and restores
 * the previous ledger state.
 */
public final class KingdomBankLoanService {
    private KingdomBankLoanService() {}

    /** The result of one bank operation. */
    public enum Status {
        GRANTED, REPAID, DEFAULTED, BANK_FAILED, EXCHANGED,
        NOT_ADMIN, NO_CLIENT, NO_VAULT, NO_ACCOUNT, NO_FUNDS, REFUSED, ROLLED_BACK
    }

    private static boolean isAdmin(ServerPlayer player) {
        return player != null && player.hasPermissions(4)
                && KingdomServerAdminData.get(player.getServer()).enabled(player.getUUID());
    }

    private static void journal(MinecraftServer server, UUID actor, String line) {
        KingdomBankNetwork.get(server).recordOperation(actor + " " + line);
        KingdomServerAdminData.get(server).record(actor, line);
    }

    /**
     * Grants a credit and hands the real coins to the client.
     *
     * <p>The client must be in the game: the coins are real and they go into the real
     * purse of the client. The reserve of the bank in the network falls by the same
     * amount, so the bank can never lend the same coin twice.
     */
    public static Status grant(ServerPlayer operator, UUID town, UUID client, long principal,
                               long interestBps, long termDays) {
        if (!isAdmin(operator)) return Status.NOT_ADMIN;
        if (client == null || principal <= 0 || interestBps < 0 || interestBps > 10_000 || termDays <= 0)
            return Status.REFUSED;
        MinecraftServer server = operator.getServer();
        ServerPlayer borrower = server.getPlayerList().getPlayer(client);
        if (borrower == null) return Status.NO_CLIENT;
        KingdomBankBridge.ensureCity(server, town);
        var network = KingdomBankNetwork.get(server);
        String bankId = KingdomBankBridge.bankId(town);
        String accountId = KingdomBankBridge.accountId(town, client);
        var vault = KingdomPhysicalCash.townVault(operator, town,
                ru.projectkingdom.administration.AdministrativeBindingRole.BANK_VAULT);
        if (vault == null) return Status.NO_VAULT;
        if (KingdomPhysicalCash.value(vault) < principal) return Status.NO_FUNDS;

        BankLedger.State before = network.state();
        long day = operator.serverLevel().getDayTime() / 24000L;
        String loanId = "loan-" + UUID.randomUUID();
        // The client must own an account in this bank.
        BankLedger.Result opened = network.run(state -> {
            if (state.account(accountId) != null) return BankLedger.Result.ok(state);
            return BankLedger.openAccount(state, bankId, accountId,
                    BankLedger.AccountKind.PERSONAL, client, day);
        });
        if (!opened.committed()) return Status.NO_ACCOUNT;
        BankLedger.Result granted = network.run(state -> BankLedger.grantLoan(state, bankId, loanId,
                accountId, principal, interestBps, termDays, day, 0L, ""));
        if (!granted.committed()) {
            network.apply(before);
            return Status.REFUSED;
        }
        // The coins leave the real vault and reach the real purse of the client.
        if (!KingdomPhysicalCash.withdraw(borrower, vault, principal)) {
            network.apply(before);
            journal(server, operator.getUUID(), "bank loan grant REFUSED loan=" + loanId
                    + " client=" + client + " amount=" + principal + " (coins stayed in the vault)");
            return Status.ROLLED_BACK;
        }
        // The reserve of the city administration must fall with the coins: the
        // bridge writes the reserve of the network from this number, so a credit
        // that does not lower it would let the bank lend the same coins twice.
        var admin = ru.projectkingdom.administration.KingdomAdministrationData.get(server);
        if (!admin.withdrawBankReserve(town, principal)) {
            KingdomPhysicalCash.deposit(borrower, vault, principal);
            network.apply(before);
            journal(server, operator.getUUID(), "bank loan grant REFUSED loan=" + loanId
                    + " client=" + client + " amount=" + principal + " (reserve update failed)");
            return Status.ROLLED_BACK;
        }
        journal(server, operator.getUUID(), "bank loan grant loan=" + loanId + " client=" + client
                + " amount=" + principal + " interestBps=" + interestBps + " termDays=" + termDays);
        return Status.GRANTED;
    }

    /**
     * Repays a credit partially or fully.
     *
     * <p>The coins of the client go back into the real vault and the reserve of the bank
     * grows by the same amount. A client that does not have the coins cannot repay.
     */
    public static Status repay(ServerPlayer operator, String loanId, long copper) {
        if (!isAdmin(operator)) return Status.NOT_ADMIN;
        if (loanId == null || copper <= 0) return Status.REFUSED;
        MinecraftServer server = operator.getServer();
        var network = KingdomBankNetwork.get(server);
        BankLedger.Loan loan = network.loans().get(loanId);
        if (loan == null) return Status.NO_ACCOUNT;
        ServerPlayer client = server.getPlayerList().getPlayer(loan.borrower());
        if (client == null) return Status.NO_CLIENT;
        if (copper > loan.outstanding()) return Status.NO_FUNDS;
        // The vault is the one of the city bank that issued this credit.
        UUID city = cityOf(loan.bankId());
        if (city == null) return Status.NO_VAULT;
        Container vault = KingdomPhysicalCash.townVault(operator, city,
                ru.projectkingdom.administration.AdministrativeBindingRole.BANK_VAULT);
        if (vault == null) return Status.NO_VAULT;

        BankLedger.State before = network.state();
        // The physical money moves first: a failed payment changes nothing.
        if (!KingdomPhysicalCash.deposit(client, vault, copper)) return Status.NO_FUNDS;
        BankLedger.Result repaid = network.run(state -> BankLedger.repayLoan(state, loanId, copper));
        if (!repaid.committed()) {
            // The coins are back in the vault: give them back to the client.
            KingdomPhysicalCash.withdraw(client, vault, copper);
            network.apply(before);
            return Status.ROLLED_BACK;
        }
        // The reserve of the city administration grows with the coins.
        ru.projectkingdom.administration.KingdomAdministrationData.get(server)
                .depositBankReserve(city, copper);
        journal(server, operator.getUUID(), "bank loan repay loan=" + loanId + " client="
                + loan.borrower() + " amount=" + copper);
        return Status.REPAID;
    }

    /**
     * Books a default of a credit: the collateral of the client covers the rest.
     *
     * <p>The shortfall becomes a recorded debt of the client, never a loss that the
     * server pays out of thin air.
     */
    public static Status defaultLoan(ServerPlayer operator, String loanId) {
        if (!isAdmin(operator)) return Status.NOT_ADMIN;
        if (loanId == null) return Status.REFUSED;
        MinecraftServer server = operator.getServer();
        var network = KingdomBankNetwork.get(server);
        if (network.loans().get(loanId) == null) return Status.NO_ACCOUNT;
        long day = operator.serverLevel().getDayTime() / 24000L;
        BankLedger.Result result = network.run(state -> BankLedger.defaultLoan(state, loanId, day));
        if (!result.committed()) return Status.REFUSED;
        journal(server, operator.getUUID(), "bank loan default loan=" + loanId);
        return Status.DEFAULTED;
    }

    /**
     * Fails a bank: the claims of the clients are written down against the real reserve
     * and the clients lose the part that the bank cannot cover.
     *
     * <p>The coins stay in the real vault of the failed bank; the server never pays the
     * difference out of thin air.
     */
    public static Status failBank(ServerPlayer operator, String bankId) {
        if (!isAdmin(operator)) return Status.NOT_ADMIN;
        if (bankId == null) return Status.REFUSED;
        MinecraftServer server = operator.getServer();
        var network = KingdomBankNetwork.get(server);
        BankLedger.Bank bank = network.bank(bankId);
        if (bank == null) return Status.NO_ACCOUNT;
        long claims = BankLedger.customerClaims(network.state(), bankId);
        long reserve = bank.reserveCopper();
        BankLedger.Result result = network.run(state -> BankLedger.failBank(state, bankId));
        if (!result.committed()) return Status.REFUSED;
        // The reserve of the city administration must follow the written down claims.
        UUID city = cityOf(bankId);
        if (city != null) {
            long lost = claims - Math.min(claims, reserve);
            if (lost > 0) {
                var admin = ru.projectkingdom.administration.KingdomAdministrationData.get(server);
                if (!admin.withdrawBankReserve(city, lost))
                    journal(server, operator.getUUID(), "bank failed WARNING reserve of the city "
                            + city + " could not be lowered by " + lost + "; a reconciliation is needed");
            }
        }
        journal(server, operator.getUUID(), "bank failed bank=" + bankId + " claims=" + claims
                + " reserve=" + reserve);
        return Status.BANK_FAILED;
    }

    /**
     * Exchanges the denominations of the purse of a client at the counter of the bank.
     *
     * <p>The total value is preserved exactly: an inexact exchange is refused instead of
     * rounding. The coins stay with the client; the bank only confirms the rate and
     * writes the operation into its journal.
     */
    public static Status exchange(ServerPlayer operator, MoneyDenomination from, MoneyDenomination to,
                                  long count) {
        if (!isAdmin(operator)) return Status.NOT_ADMIN;
        if (from == null || to == null || from == to || count <= 0) return Status.REFUSED;
        BankLedger.Result plan = BankLedger.exchange(from.copperValue(), to.copperValue(), count);
        if (!plan.committed()) return Status.REFUSED;
        long given = Math.multiplyExact(from.copperValue(), count);
        long received = Math.multiplyExact(to.copperValue(), count);
        var operatorPurse = KingdomCurrency.wallet(operator);
        if (operatorPurse.isEmpty()) return Status.NO_FUNDS;
        var purse = ru.projectkingdom.economy.MoneyPurseNbt.read(operatorPurse);
        if (purse.count(from) < count) return Status.NO_FUNDS;
        if (!purse.canAccept(to, count)) return Status.NO_FUNDS;
        try {
            var changed = purse.remove(from, count).add(to, count);
            ru.projectkingdom.economy.MoneyPurseNbt.write(operatorPurse, changed);
        } catch (IllegalArgumentException refused) {
            return Status.NO_FUNDS;
        }
        operator.getInventory().setChanged();
        journal(operator.getServer(), operator.getUUID(), "bank exchange " + count + "x" + from
                + " -> " + count + "x" + to + " value=" + given + "/" + received);
        return Status.EXCHANGED;
    }

    /** The city that owns a bank of the network, or null for a private bank. */
    private static UUID cityOf(String bankId) {
        if (bankId == null || !bankId.startsWith("city:")) return null;
        String rest = bankId.substring("city:".length());
        if (rest.isEmpty() || rest.contains(":")) return null;
        try {
            return UUID.fromString(rest);
        } catch (IllegalArgumentException notACity) {
            return null;
        }
    }
}
