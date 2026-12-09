package ru.projectkingdom.life;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import java.util.UUID;

/** Localized player controls for death, spirit return, succession, and paid ritual. */
public final class KingdomLifeCommands {
    private KingdomLifeCommands() {}
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var life = Commands.literal("life");
        life.then(Commands.literal("status").executes(context -> status(context.getSource().getPlayerOrException())));
        var heir = Commands.literal("heir");
        heir.then(Commands.argument("player", StringArgumentType.word()).executes(context ->
                nominate(context.getSource().getPlayerOrException(), StringArgumentType.getString(context, "player"))));
        life.then(heir);
        life.then(Commands.literal("spirit").executes(context -> spirit(context.getSource().getPlayerOrException())));
        var inherit = Commands.literal("inherit");
        inherit.then(Commands.argument("deceased", StringArgumentType.word()).executes(context ->
                inherit(context.getSource().getPlayerOrException(), StringArgumentType.getString(context, "deceased"))));
        life.then(inherit);
        var resurrect = Commands.literal("resurrect");
        resurrect.then(Commands.argument("ghost", StringArgumentType.word()).executes(context ->
                resurrect(context.getSource().getPlayerOrException(), StringArgumentType.getString(context, "ghost"))));
        life.then(resurrect);
        life.executes(context -> status(context.getSource().getPlayerOrException()));
        dispatcher.register(Commands.literal("kingdom").then(life));
    }
    private static int status(ServerPlayer player) {
        long now = player.getServer().overworld().getGameTime();
        KingdomLifeData data = KingdomLifeData.get(player.getServer());
        var person = data.person(player.getUUID(), now);
        String text = "Состояние: " + ruState(person.state()) + "; возраст: " + data.age(player.getUUID(), now)
                + "; наследник: " + (person.nominatedHeir() == null ? "не выбран" : person.nominatedHeir());
        player.sendSystemMessage(Component.literal("[Жизнь] " + text)); return 1;
    }
    private static int nominate(ServerPlayer player, String name) {
        ServerPlayer heir = player.getServer().getPlayerList().getPlayerByName(name);
        if (heir == null || !KingdomLifeData.get(player.getServer()).nominateHeir(player.getUUID(), heir.getUUID(),
                player.getServer().overworld().getGameTime())) {
            player.sendSystemMessage(Component.literal("[Жизнь] Наследник не найден в сети или назначение сейчас недоступно.")); return 0;
        }
        ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(player,ru.projectkingdom.quest.AvalonQuestHooks.Fact.HEIR_NOMINATED);
        player.sendSystemMessage(Component.literal("[Династия] Наследник назначен: " + heir.getGameProfile().getName() + ".")); return 1;
    }
    private static int spirit(ServerPlayer player) {
        if (!KingdomLifeData.get(player.getServer()).beginSpiritReturn(player.getUUID(), player.getServer().overworld().getGameTime())) {
            player.sendSystemMessage(Component.literal("[Мир духов] Путь доступен только непринятому призраку.")); return 0;
        }
        player.sendSystemMessage(Component.literal("[Мир духов] Начался бесплатный путь. Возвращение произойдёт через 3 игровых дня у прежнего тела.")); return 1;
    }
    private static int inherit(ServerPlayer heir, String rawUuid) {
        UUID deceased = resolvePlayer(heir, rawUuid);
        boolean transferred = deceased != null && KingdomLifeService.inheritEstate(heir.getServer(), deceased, heir.getUUID());
        heir.sendSystemMessage(Component.literal(transferred
                ? "[Наследство] Переданы предприятия, личные банковские требования и частные имущественные права. Государственные должности не переходят по наследству."
                : "[Наследство] Передача невозможна: вы не назначены наследником, уже принято наследство или есть конфликт счетов/лимита предприятий."));
        return transferred ? 1 : 0;
    }
    private static int resurrect(ServerPlayer payer, String rawUuid) {
        UUID ghost = resolvePlayer(payer, rawUuid);
        return ghost != null && KingdomLifeService.resurrectAtTemple(payer, ghost) ? 1 : 0;
    }
    private static UUID resolvePlayer(ServerPlayer actor, String raw) {
        UUID parsed = parse(raw);
        if (parsed != null) return parsed;
        ServerPlayer online = actor.getServer().getPlayerList().getPlayerByName(raw);
        return online == null ? null : online.getUUID();
    }
    private static UUID parse(String raw) {
        try { return UUID.fromString(raw); } catch (IllegalArgumentException ex) { return null; }
    }
    private static String ruState(KingdomLifeData.State state) {
        return switch (state) { case ALIVE -> "жив"; case GHOST -> "призрак"; case SPIRIT -> "мир духов"; case ARCHIVED -> "умерший персонаж, архив"; };
    }
}
