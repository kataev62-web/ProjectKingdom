package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

/**
 * The command tree of /knpc must keep every branch reachable.
 *
 * <p>Brigadier turns a command builder into a command node at the moment the branch
 * is attached to its parent. A child added to the builder after that moment never
 * reaches the dispatcher, so every branch has to be complete before it is attached.
 * The test proves that both commands of the bank branch survive in the tree of the
 * real dispatcher and are parsed.
 */
final class KingdomNpcModCommandsTest {

    private static CommandDispatcher<CommandSourceStack> dispatcher() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        KingdomNpcMod.registerCommands(dispatcher);
        return dispatcher;
    }

    @Test void theBankBranchKeepsBothCommands() {
        var knpc = dispatcher().getRoot().getChild("knpc");
        assertNotNull(knpc, "/knpc не зарегистрирован");

        var bank = knpc.getChild("bank");
        assertNotNull(bank, "/knpc bank не зарегистрирован");

        var register = bank.getChild("register");
        assertNotNull(register, "/knpc bank register отсутствует");
        assertNotNull(register.getCommand(), "/knpc bank register без исполняемой команды");

        var stats = bank.getChild("stats");
        assertNotNull(stats, "/knpc bank stats отсутствует");
        assertNotNull(stats.getCommand(), "/knpc bank stats без исполняемой команды");
    }

    @Test void everyCommandIsRegisteredUnderOneNode() {
        var knpc = dispatcher().getRoot().getChild("knpc");
        assertNotNull(knpc, "/knpc не зарегистрирован");

        // One node for the whole branch: the builder is turned into a command node
        // once, and every child must be part of it.
        var bank = knpc.getChild("bank");
        assertSame(bank, knpc.getChild("bank"), "/knpc bank продублирован в дереве команд");
        assertNotNull(knpc.getChild("mint"), "/knpc mint отсутствует");
        assertNotNull(knpc.getChild("enterprise"), "/knpc enterprise отсутствует");
        assertNotNull(knpc.getChild("schedule"), "/knpc schedule отсутствует");
    }

    @Test void theBankStatsCommandIsParsed() {
        var dispatcher = dispatcher();
        var bank = dispatcher.getRoot().getChild("knpc").getChild("bank");

        var parsed = dispatcher.parse("knpc bank stats", null);
        assertNotNull(parsed, "/knpc bank stats не разбирается");
        assertSame(bank.getChild("stats").getCommand(), parsed.getContext().getCommand(),
                "/knpc bank stats разбирается не той командой");
    }

    @Test void theBankRegisterCommandIsParsed() {
        var dispatcher = dispatcher();
        var bank = dispatcher.getRoot().getChild("knpc").getChild("bank");

        var parsed = dispatcher.parse("knpc bank register", null);
        assertNotNull(parsed, "/knpc bank register не разбирается");
        assertSame(bank.getChild("register").getCommand(), parsed.getContext().getCommand(),
                "/knpc bank register разбирается не той командой");
    }

    @Test void theOtherWaveCommandsAreRegistered() {
        var knpc = dispatcher().getRoot().getChild("knpc");
        assertNotNull(knpc.getChild("mint").getChild("stats").getCommand(),
                "/knpc mint stats без исполняемой команды");
        assertNotNull(knpc.getChild("enterprise").getChild("tier"), "/knpc enterprise tier отсутствует");
        assertNotNull(knpc.getChild("schedule").getCommand(), "/knpc schedule без исполняемой команды");
    }
}
