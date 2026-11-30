package ru.projectkingdom.state;

import java.util.List;
import java.util.UUID;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import ru.projectkingdom.npc.KingdomCivicsData;

/**
 * Серверные операции государственного управления.
 *
 * <p>Команды — это операции над теми же данными, которые отдаёт
 * {@link KingdomGovernanceApi}: интерфейс книги и карт вызывает те же
 * серверные операции, поэтому логика не расходится.
 */
public final class KingdomStateCommands {
    private KingdomStateCommands() {}

    public static void register(RegisterCommandsEvent event) {
        register(event.getDispatcher());
    }

    private static void register(CommandDispatcher<CommandSourceStack> root) {
        var command = Commands.literal("kstate");

        command.then(Commands.literal("info").executes(ctx -> {
            var server = ctx.getSource().getServer();
            var viewer = ctx.getSource().getPlayer();
            UUID stateId = KingdomGovernanceApi.stateOf(server,
                    viewer == null ? null : viewer.getUUID());
            if (stateId == null) {
                reply(ctx.getSource(), "Вы не состоите в государстве.");
                return 0;
            }
            var view = KingdomGovernanceApi.state(server, stateId);
            reply(ctx.getSource(), "Государство: " + view.name());
            reply(ctx.getSource(), "Правитель: " + KingdomGovernanceApi.nameOf(server, view.ruler()));
            reply(ctx.getSource(), "Столица: " + view.capitalName());
            reply(ctx.getSource(), "Граждан: " + view.citizens() + ", городов: " + view.cities()
                    + ", чанков границы: " + view.borderChunks());
            reply(ctx.getSource(), "Резерв казны столицы: " + view.treasuryReserve() + " медных.");
            for (var office : view.offices()) reply(ctx.getSource(), "Должность: " + office);
            for (var law : view.laws().entrySet())
                reply(ctx.getSource(), "Закон «" + law.getKey() + "»: " + law.getValue());
            return 1;
        }));

        command.then(Commands.literal("list").executes(ctx -> {
            var server = ctx.getSource().getServer();
            var states = KingdomStateData.get(server);
            if (states.states().isEmpty()) {
                reply(ctx.getSource(), "Государств пока нет.");
                return 0;
            }
            var settlements = KingdomGovernanceApi.settlements(server);
            for (var state : states.states()) {
                int towns = 0;
                for (var settlement : settlements)
                    if (state.id().equals(settlement.stateId())) towns++;
                reply(ctx.getSource(), state.name() + " — правитель "
                        + KingdomGovernanceApi.nameOf(server, state.ruler())
                        + ", городов: " + towns
                        + ", чанков границы: " + states.borderSize(state.id()));
            }
            return states.states().size();
        }));

        command.then(Commands.literal("settlements").executes(ctx -> {
            var settlements = KingdomGovernanceApi.settlements(ctx.getSource().getServer());
            if (settlements.isEmpty()) {
                reply(ctx.getSource(), "Поселений пока нет.");
                return 0;
            }
            for (var settlement : settlements)
                reply(ctx.getSource(), settlement.name() + " [" + settlement.settlementId() + "] — "
                        + (settlement.stateName() == null ? "без государства" : settlement.stateName())
                        + ", ранг " + settlement.rank()
                        + ", участков " + settlement.plots()
                        + ", жителей " + settlement.residents()
                        + (settlement.external() ? ", внешнее поселение" : ""));
            return settlements.size();
        }));

        command.then(Commands.literal("found")
            .then(Commands.argument("name", StringArgumentType.string()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var outcome = KingdomStateService.foundState(player,
                        StringArgumentType.getString(ctx, "name"));
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            })));

        command.then(Commands.literal("name")
            .then(Commands.argument("name", StringArgumentType.string()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var outcome = KingdomStateService.renameState(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()),
                        StringArgumentType.getString(ctx, "name"));
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            })));

        command.then(Commands.literal("ruler")
            .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var target = EntityArgument.getPlayer(ctx, "player");
                var outcome = KingdomStateService.transferPower(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()),
                        target.getUUID());
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            })));

        command.then(Commands.literal("appoint")
            .then(Commands.argument("office", StringArgumentType.word())
            .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var office = parseOffice(StringArgumentType.getString(ctx, "office"));
                if (office == null) {
                    reply(ctx.getSource(), "Неизвестная должность.");
                    return 0;
                }
                var target = EntityArgument.getPlayer(ctx, "player");
                var outcome = KingdomStateService.appoint(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()),
                        office, target.getUUID());
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            }))));

        command.then(Commands.literal("dismiss")
            .then(Commands.argument("office", StringArgumentType.word()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var office = parseOffice(StringArgumentType.getString(ctx, "office"));
                if (office == null) {
                    reply(ctx.getSource(), "Неизвестная должность.");
                    return 0;
                }
                var outcome = KingdomStateService.dismiss(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()), office);
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            })));

        command.then(Commands.literal("citizen")
            .then(Commands.literal("add")
            .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var target = EntityArgument.getPlayer(ctx, "player");
                var outcome = KingdomStateService.grantCitizenship(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()),
                        target.getUUID());
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            })))
            .then(Commands.literal("remove")
            .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var target = EntityArgument.getPlayer(ctx, "player");
                var outcome = KingdomStateService.revokeCitizenship(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()),
                        target.getUUID());
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            }))));

        command.then(Commands.literal("law")
            .then(Commands.argument("law", StringArgumentType.word())
            .then(Commands.argument("value", StringArgumentType.string()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var law = parseLaw(StringArgumentType.getString(ctx, "law"));
                if (law == null) {
                    reply(ctx.getSource(), "Неизвестный закон.");
                    return 0;
                }
                var outcome = KingdomStateService.setLaw(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()), law,
                        StringArgumentType.getString(ctx, "value"));
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            }))));

        command.then(Commands.literal("tax")
            .then(Commands.argument("perMille", IntegerArgumentType.integer(0, 1000)).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                int rate = integer(ctx, "perMille");
                var civics = KingdomCivicsData.get(player.getServer());
                var town = civics.townOf(player.getUUID());
                if (town == null) {
                    reply(ctx.getSource(), "У вас нет поселения.");
                    return 0;
                }
                boolean may = KingdomGovernanceRights.mayTown(player.getServer(), player.getUUID(),
                        town.id(), KingdomGovernanceRights.Permission.SET_TAXES);
                if (!may) {
                    reply(ctx.getSource(), "Ставку налога устанавливает администрация города.");
                    return 0;
                }
                boolean ok = KingdomStateTaxation.get(player.getServer()).setCityRate(town.id(), rate);
                reply(ctx.getSource(), ok ? "Ставка налога города: " + rate + " промилле."
                        : "Ставка вне диапазона 0..1000.");
                return ok ? 1 : 0;
            })));

        command.then(Commands.literal("relation")
            .then(Commands.argument("state", StringArgumentType.word())
            .then(Commands.argument("relation", StringArgumentType.word()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var states = KingdomStateData.get(player.getServer());
                var other = states.stateByName(StringArgumentType.getString(ctx, "state"));
                if (other == null) {
                    reply(ctx.getSource(), "Государство не найдено.");
                    return 0;
                }
                var relation = parseRelation(StringArgumentType.getString(ctx, "relation"));
                if (relation == null) {
                    reply(ctx.getSource(), "Неизвестное отношение.");
                    return 0;
                }
                var outcome = KingdomStateService.setRelation(player,
                        KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID()),
                        other.id(), relation);
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            }))));

        command.then(Commands.literal("cities").executes(ctx -> {
            ServerPlayer player = player(ctx.getSource());
            UUID stateId = KingdomGovernanceApi.stateOf(player.getServer(), player.getUUID());
            if (stateId == null) {
                reply(ctx.getSource(), "Вы не состоите в государстве.");
                return 0;
            }
            var civics = KingdomCivicsData.get(player.getServer());
            int count = 0;
            for (var town : civics.towns()) {
                if (!stateId.equals(town.nation())) continue;
                reply(ctx.getSource(), town.name() + " — мэр "
                        + KingdomGovernanceApi.nameOf(player.getServer(), town.mayor()));
                count++;
            }
            return count;
        }));

        command.then(Commands.literal("permit")
            .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                var target = EntityArgument.getPlayer(ctx, "player");
                var level = player.serverLevel();
                var outcome = KingdomStateService.issueFoundingPermission(player, target.getUUID(),
                        level.dimension().location().toString(), player.blockPosition().getX() >> 4,
                        player.blockPosition().getZ() >> 4, 24L * 60 * 60 * 1000L);
                reply(ctx.getSource(), outcome.message());
                return outcome.ok() ? 1 : 0;
            })));

        command.then(Commands.literal("obligations").executes(ctx -> {
            UUID stateId = KingdomGovernanceApi.stateOf(ctx.getSource().getServer(),
                    ctx.getSource().getPlayer() == null ? null : ctx.getSource().getPlayer().getUUID());
            if (stateId == null) {
                reply(ctx.getSource(), "Вы не состоите в государстве.");
                return 0;
            }
            var states = KingdomStateData.get(ctx.getSource().getServer());
            List<KingdomStateData.Obligation> open =
                    states.obligations(stateId, KingdomStateData.ObligationStatus.OPEN);
            for (var obligation : open)
                reply(ctx.getSource(), obligation.kind().title() + ": " + obligation.copper()
                        + " медных, срок " + obligation.dueAt() + ", доставка "
                        + obligation.delivery().title());
            return open.size();
        }));

        command.then(Commands.literal("land")
            .then(Commands.argument("chunkX", IntegerArgumentType.integer())
            .then(Commands.argument("chunkZ", IntegerArgumentType.integer()).executes(ctx -> {
                ServerPlayer player = player(ctx.getSource());
                int cx = integer(ctx, "chunkX");
                int cz = integer(ctx, "chunkZ");
                reply(ctx.getSource(), KingdomGovernanceApi.landStatus(player.getServer(),
                        player.serverLevel().dimension().location().toString(), cx, cz));
                return 1;
            }))));

        root.register(command);
    }

    private static KingdomStateData.Office parseOffice(String value) {
        for (var office : KingdomStateData.Office.values())
            if (office.name().equalsIgnoreCase(value)) return office;
        return null;
    }

    private static KingdomStateLaws.Law parseLaw(String value) {
        for (var law : KingdomStateLaws.Law.values())
            if (law.name().equalsIgnoreCase(value)) return law;
        return null;
    }

    private static KingdomStateData.Relation parseRelation(String value) {
        for (var relation : KingdomStateData.Relation.values())
            if (relation.name().equalsIgnoreCase(value)) return relation;
        return null;
    }

    private static ServerPlayer player(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        return source.getPlayerOrException();
    }

    private static void reply(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal("[Государство] " + message), false);
    }

    private static int integer(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context,
                               String name) {
        return com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(context, name);
    }
}
