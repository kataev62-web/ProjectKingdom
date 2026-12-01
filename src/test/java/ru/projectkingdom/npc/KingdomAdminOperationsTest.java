package ru.projectkingdom.npc;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

/**
 * The administrative contour of task #09 must stay reachable in the real tree.
 *
 * <p>Brigadier turns a command builder into a command node at the moment the branch is
 * attached to its parent. A child added to the builder after that moment never reaches
 * the dispatcher, so every branch has to be complete before it is attached.
 */
final class KingdomAdminOperationsTest {

    @org.junit.jupiter.api.BeforeAll
    static void bootstrap() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    private static CommandDispatcher<CommandSourceStack> dispatcher() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.getRoot().addChild(KingdomServerAdminCommands.root().build());
        return dispatcher;
    }

    private static com.mojang.brigadier.tree.CommandNode<CommandSourceStack> admin() {
        var node = dispatcher().getRoot().getChild("admin");
        assertNotNull(node, "/kingdom admin не зарегистрирован");
        return node;
    }

    @Test void theAdminTreeKeepsTheOlderBranches() {
        var admin = admin();
        assertNotNull(admin.getChild("city"), "/kingdom admin city отсутствует");
        assertNotNull(admin.getChild("kingdom"), "/kingdom admin kingdom отсутствует");
        assertNotNull(admin.getChild("audit"), "/kingdom admin audit отсутствует");
        assertNotNull(admin.getChild("status"), "/kingdom admin status отсутствует");
    }

    @Test void theBankBranchKeepsTheNewOperations() {
        var bank = admin().getChild("bank");
        assertNotNull(bank, "/kingdom admin bank отсутствует");
        assertNotNull(bank.getChild("stats"), "/kingdom admin bank stats отсутствует");
        assertNotNull(bank.getChild("loans"), "/kingdom admin bank loans отсутствует");
        assertNotNull(bank.getChild("journal"), "/kingdom admin bank journal отсутствует");
        assertNotNull(bank.getChild("exchange"), "/kingdom admin bank exchange отсутствует");
        var loan = bank.getChild("loan");
        assertNotNull(loan, "/kingdom admin bank loan отсутствует");
        assertNotNull(loan.getChild("grant"), "/kingdom admin bank loan grant отсутствует");
        assertNotNull(loan.getChild("repay"), "/kingdom admin bank loan repay отсутствует");
        assertNotNull(loan.getChild("default"), "/kingdom admin bank loan default отсутствует");
        var fail = bank.getChild("fail");
        assertNotNull(fail, "/kingdom admin bank fail отсутствует");
        assertNotNull(fail.getChild("preview"), "/kingdom admin bank fail preview отсутствует");
    }

    @Test void theWorldBranchKeepsTheConfirmedResourceGrant() {
        var world = admin().getChild("world");
        assertNotNull(world, "/kingdom admin world отсутствует");
        assertNotNull(world.getChild("teleport"), "/kingdom admin world teleport отсутствует");
        assertNotNull(world.getChild("diagnose"), "/kingdom admin world diagnose отсутствует");
        var resource = world.getChild("resource");
        assertNotNull(resource, "/kingdom admin world resource отсутствует");
        assertNotNull(resource.getChild("preview"), "/kingdom admin world resource preview отсутствует");
    }

    @Test void theMintNpcAndEnterpriseBranchesExist() {
        var admin = admin();
        assertNotNull(admin.getChild("mint"), "/kingdom admin mint отсутствует");
        assertNotNull(admin.getChild("npc"), "/kingdom admin npc отсутствует");
        assertNotNull(admin.getChild("enterprise"), "/kingdom admin enterprise отсутствует");
    }

    @Test void theBankStatsCommandIsExecutable() {
        var bank = admin().getChild("bank");
        assertNotNull(bank.getChild("stats").getCommand(),
                "/kingdom admin bank stats без исполняемой команды");
    }

    @Test void theLoanGrantCommandKeepsItsArguments() {
        var loan = admin().getChild("bank").getChild("loan");
        var grant = loan.getChild("grant");
        assertTrue(grant.getChildren().size() >= 1,
                "у /kingdom admin bank loan grant нет аргументов: "
                        + grant.getChildren().stream().map(node -> node.getName()).toList());
        assertNotNull(grant.getChildren().iterator().next().getChild("client"),
                "у /kingdom admin bank loan grant нет аргумента client");
    }

    @Test void theResourceGrantNeedsItsConfirmationCode() {
        var resource = admin().getChild("world").getChild("resource");
        var grant = resource.getChild("player");
        assertNotNull(grant, "/kingdom admin world resource player отсутствует");
        var code = grant.getChild("item").getChild("count").getChild("code");
        assertNotNull(code, "выдача ресурса должна требовать код подтверждения");
        assertNotNull(code.getCommand(), "выдача ресурса без исполняемой команды");
    }
}
