package ru.projectkingdom.npc;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import ru.projectkingdom.economy.BankLedger;
import ru.projectkingdom.economy.MoneyDenomination;
import ru.projectkingdom.enterprise.EnterpriseTier;

/**
 * The administrative contour of the world (task #09, §1).
 *
 * <p>Every command of this tree is checked twice: the operator needs the permission
 * level 4 and the enabled administrator mode of {@link KingdomServerAdminData}. Every
 * command that changes money, a person, an enterprise or the world writes one line into
 * the journal of the administration.
 *
 * <p>The irreversible operations ask for a confirmation code first, exactly like the
 * deletion of a city: the code lives two minutes and the operation repeats the check of
 * its own preconditions before it touches anything.
 */
public final class KingdomAdminOperations {
    private KingdomAdminOperations() {}

    private record Pending(String action, String token, long expires) {}
    private static final Map<UUID, Pending> PENDING = new HashMap<>();

    private static void reply(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal("[Администратор] " + message), false);
    }

    private static boolean admin(CommandSourceStack source) {
        return source.hasPermission(4) && (source.getEntity() == null
                || (source.getEntity() instanceof ServerPlayer player
                && KingdomServerAdminData.get(source.getServer()).enabled(player.getUUID())));
    }

    private static UUID actor(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? player.getUUID() : new UUID(0L, 0L);
    }

    private static void journal(CommandSourceStack source, String line) {
        KingdomServerAdminData.get(source.getServer()).record(actor(source), line);
    }

    private static int refuse(CommandSourceStack source, String message) {
        reply(source, message);
        return 0;
    }

    /** Prepares an irreversible operation and returns its confirmation code. */
    private static String prepare(CommandSourceStack source, String action, String description) {
        String token = UUID.randomUUID().toString().substring(0, 8);
        PENDING.put(actor(source), new Pending(action, token, System.currentTimeMillis() + 120_000L));
        reply(source, "ПОДТВЕРЖДЕНИЕ: " + description
                + " Повтори команду с кодом " + token + " в течение двух минут.");
        return token;
    }

    /** Checks the confirmation code of an irreversible operation. */
    private static boolean confirmed(CommandSourceStack source, String action, String token) {
        Pending pending = PENDING.remove(actor(source));
        if (pending == null || !pending.action().equals(action) || !pending.token().equals(token)
                || System.currentTimeMillis() > pending.expires()) {
            reply(source, "Неверное подтверждение или срок истёк. Сначала команда preview.");
            return false;
        }
        return true;
    }

    private static UUID uuid(CommandSourceStack source, String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException malformed) {
            reply(source, "Нужен полный UUID.");
            return null;
        }
    }

    /** Mounts every administrative branch into the admin tree. */
    public static void mount(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(bank());
        root.then(mint());
        root.then(npc());
        root.then(enterprise());
        root.then(market());
        root.then(housing());
        root.then(settlement());
        root.then(world());
    }

    // ------------------------------------------------------------- settlement

    /**
     * The census of the settlements of the Kingdom.
     *
     * <p>The population, the capacity and the number of the free beds are the
     * numbers of the Kingdom: the blueprint of MCA shows the very same
     * numbers for the same settlement.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> settlement() {
        var node = Commands.literal("settlement");
        node.then(Commands.literal("list").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
            var server = ctx.getSource().getServer();
            var civics = KingdomCivicsData.get(server);
            for (var town : civics.towns())
                reply(ctx.getSource(), censusLine(server, town.id()));
            return 1;
        }));
        node.then(Commands.literal("info")
                .then(Commands.argument("town", StringArgumentType.string())
                        .executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            UUID town = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "town"));
                            if (town == null) return 0;
                            reply(ctx.getSource(), censusLine(ctx.getSource().getServer(), town));
                            return 1;
                        })));
        return node;
    }

    /** One line of the census of a settlement. */
    private static String censusLine(net.minecraft.server.MinecraftServer server, UUID town) {
        var census = ru.projectkingdom.settlement.KingdomSettlementCensus.of(server, town);
        return "Поселение " + (census.name().isEmpty() ? town.toString() : census.name())
                + " (" + town + ")"
                + " | жителей " + census.population()
                + " | жилых мест " + census.capacity()
                + " | заселено " + census.housed()
                + " | свободно " + census.freePlaces()
                + " | коек в таверне " + census.tavernBeds()
                + ", занято " + census.tavernOccupied();
    }

    // ------------------------------------------------------------------ market

    /**
     * The real market of the Kingdom: a block, a record, a goods warehouse and
     * a cashbox. The goods are listed only when they really lie in the warehouse.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> market() {
        var node = Commands.literal("market");
        node.then(Commands.literal("found")
                .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                        .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                        .then(Commands.argument("owner", StringArgumentType.word())
                                                .then(Commands.argument("price", IntegerArgumentType.integer(1, 100000))
                                                        .executes(ctx -> {
                                                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                                            UUID owner = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "owner"));
                                                            if (owner == null) return 0;
                                                            var pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                                                                    IntegerArgumentType.getInteger(ctx, "y"),
                                                                    IntegerArgumentType.getInteger(ctx, "z"));
                                                            var result = KingdomAdminSetup.foundMarket(ctx.getSource().getServer(),
                                                                    ctx.getSource().getLevel(), pos, owner,
                                                                    IntegerArgumentType.getInteger(ctx, "price"));
                                                            journal(ctx.getSource(), "market found " + pos.toShortString() + " " + owner);
                                                            reply(ctx.getSource(), result.message());
                                                            return result.ok() ? 1 : 0;
                                                        })))))));
        node.then(Commands.literal("bind")
                .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("role", StringArgumentType.word())
                                .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                        .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                                        .executes(ctx -> {
                                                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                                            UUID id = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "id"));
                                                            if (id == null) return 0;
                                                            String role = StringArgumentType.getString(ctx, "role").trim().toLowerCase(java.util.Locale.ROOT);
                                                            if (!role.equals("goods") && !role.equals("товары") && !role.equals("cashbox")
                                                                    && !role.equals("касса"))
                                                                return refuse(ctx.getSource(), "Роль привязки: goods или cashbox.");
                                                            var pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                                                                    IntegerArgumentType.getInteger(ctx, "y"),
                                                                    IntegerArgumentType.getInteger(ctx, "z"));
                                                            var result = KingdomAdminSetup.bindMarket(ctx.getSource().getServer(),
                                                                    ctx.getSource().getLevel(), id,
                                                                    role.equals("cashbox") || role.equals("касса"), pos);
                                                            journal(ctx.getSource(), "market bind " + id + " " + role + " " + pos.toShortString());
                                                            reply(ctx.getSource(), result.message());
                                                            return result.ok() ? 1 : 0;
                                                        })))))));
        node.then(Commands.literal("stall")
                .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                        .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                        .then(Commands.argument("owner", StringArgumentType.word())
                                                .then(Commands.argument("price", IntegerArgumentType.integer(1, 100000))
                                                        .executes(ctx -> {
                                                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                                            UUID owner = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "owner"));
                                                            if (owner == null) return 0;
                                                            var pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                                                                    IntegerArgumentType.getInteger(ctx, "y"),
                                                                    IntegerArgumentType.getInteger(ctx, "z"));
                                                            var level = ctx.getSource().getLevel();
                                                            // A free plot is claimed for the owner of the stall, exactly
                                                            // like the enterprise of the same owner claims its land.
                                                            var land = KingdomTerritories.get(ctx.getSource().getServer());
                                                            if (!land.canUse(level, pos, owner)) {
                                                                var holder = land.owner(level, pos);
                                                                if (holder != null && !holder.equals(owner))
                                                                    return refuse(ctx.getSource(), "Участок торговой точки принадлежит другому владельцу.");
                                                                if (holder == null && !land.claim(level, pos, owner))
                                                                    return refuse(ctx.getSource(), "Участок торговой точки не закреплён за владельцем.");
                                                            }
                                                            boolean ok = KingdomWarehouseMarket.get(ctx.getSource().getServer())
                                                                    .register(level, pos, owner,
                                                                            IntegerArgumentType.getInteger(ctx, "price"));
                                                            journal(ctx.getSource(), "market stall " + pos.toShortString() + " " + owner);
                                                            reply(ctx.getSource(), ok
                                                                    ? "Торговая точка " + pos.toShortString() + ": владелец " + owner
                                                                        + ", цена " + IntegerArgumentType.getInteger(ctx, "price") + " мед."
                                                                    : "Точка не зарегистрирована: это не контейнер или земля не принадлежит владельцу.");
                                                            return ok ? 1 : 0;
                                                        })))))));
        node.then(Commands.literal("list")
                .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 2304))
                                        .executes(ctx -> {
                                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                            UUID id = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "id"));
                                            if (id == null) return 0;
                                            var item = ResourceLocationArgument.getId(ctx, "item").toString();
                                            var result = KingdomAdminSetup.listMarketGoods(ctx.getSource().getServer(),
                                                    ctx.getSource().getLevel(), id, item,
                                                    IntegerArgumentType.getInteger(ctx, "count"));
                                            journal(ctx.getSource(), "market list " + id + " " + item);
                                            reply(ctx.getSource(), result.message());
                                            return result.ok() ? 1 : 0;
                                        })))));
        return node;
    }

    // ------------------------------------------------------------------ housing

    /**
     * The real houses of the kingdom: a record, real beds around the house and
     * the real common chest that receives the rent.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> housing() {
        var node = Commands.literal("housing");
        node.then(Commands.literal("found")
                .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                        .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                        .then(Commands.argument("owner", StringArgumentType.word())
                                                .then(Commands.argument("town", StringArgumentType.word())
                                                        .then(Commands.argument("capacity", IntegerArgumentType.integer(1, 6))
                                                                .then(Commands.argument("price", IntegerArgumentType.integer(0, 1000000))
                                                                        .then(Commands.argument("days", IntegerArgumentType.integer(1, 30))
                                                                                .executes(ctx -> {
                                                                                    if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                                                                    return foundHouse(ctx.getSource(),
                                                                                            IntegerArgumentType.getInteger(ctx, "x"),
                                                                                            IntegerArgumentType.getInteger(ctx, "y"),
                                                                                            IntegerArgumentType.getInteger(ctx, "z"),
                                                                                            StringArgumentType.getString(ctx, "owner"),
                                                                                            StringArgumentType.getString(ctx, "town"),
                                                                                            IntegerArgumentType.getInteger(ctx, "capacity"),
                                                                                            IntegerArgumentType.getInteger(ctx, "price"),
                                                                                            IntegerArgumentType.getInteger(ctx, "days"));
                                                                                }))))))))));
        node.then(Commands.literal("list").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
            var data = ru.projectkingdom.housing.KingdomHousingData.get(ctx.getSource().getServer());
            for (var home : data.homes())
                reply(ctx.getSource(), "Дом " + home.id() + " | " + home.pos().toShortString()
                        + " | поселение " + home.townId() + " | места " + home.capacity()
                        + " | жильцы " + home.residents().size()
                        + " | аренда " + home.priceCopper() + " мед. за " + home.days() + " дн."
                        + " | кроватей " + home.beds().size());
            reply(ctx.getSource(), "Домов всего: " + data.homes().size() + ".");
            return 1;
        }));
        return node;
    }

    /** Creates the durable record of a house with the real beds and the real chest around it. */
    private static int foundHouse(CommandSourceStack source, int x, int y, int z, String ownerRaw,
                                  String townRaw, int capacity, long price, int days) {
        UUID owner = uuid(source, ownerRaw);
        if (owner == null) return 0;
        UUID town = uuid(source, townRaw);
        if (town == null) return 0;
        if (!ru.projectkingdom.housing.KingdomHousingService.validPrice(price))
            return refuse(source, "Цена вне диапазона.");
        if (!ru.projectkingdom.housing.KingdomHousingService.validDays(days))
            return refuse(source, "Срок аренды: 1, 7 или 30 дней.");
        var server = source.getServer();
        var level = source.getLevel();
        var pos = new BlockPos(x, y, z);
        if (!level.hasChunkAt(pos)) return refuse(source, "Чанк дома не загружен.");
        var data = ru.projectkingdom.housing.KingdomHousingData.get(server);
        // The house of this place is refreshed, never duplicated: the beds and
        // the chest of the world are read again into the same record.
        var existing = data.at(level.dimension().location().toString(), pos);
        UUID id = existing == null ? UUID.randomUUID() : existing.id();
        int places = existing == null ? capacity : existing.capacity();
        long rent = existing == null ? price : existing.priceCopper();
        int term = existing == null ? days : existing.days();
        var home = new ru.projectkingdom.housing.KingdomHousingData.Home(id,
                level.dimension().location().toString(), pos, owner, town.toString(), places,
                existing == null ? java.util.List.of() : existing.residents(), rent, term,
                java.util.List.of(), null, existing == null ? 0L : existing.expiresAt());
        home = ru.projectkingdom.housing.KingdomHousingService.refresh(server, level, home);
        data.put(home);
        journal(source, "housing found " + pos.toShortString() + " " + owner + " " + town);
        reply(source, "Дом " + home.id() + ": " + pos.toShortString() + " | места " + home.capacity()
                + " | аренда " + home.priceCopper() + " мед. за " + home.days() + " дн."
                + " | кроватей " + home.beds().size()
                + " | общий сундук " + (home.chest() == null ? "нет" : home.chest().toShortString()));
        return 1;
    }

    // ------------------------------------------------------------------ bank

    private static LiteralArgumentBuilder<CommandSourceStack> bank() {
        var node = Commands.literal("bank");
        node.then(Commands.literal("stats").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нужен уровень прав 4 и включённый режим администратора.");
            var network = KingdomBankNetwork.get(ctx.getSource().getServer());
            reply(ctx.getSource(), "Банковская сеть: резервов " + network.totalReserves()
                    + " медных, требований клиентов " + network.totalClaims()
                    + ", кредитов outstanding " + network.totalOutstandingLoans()
                    + ", банков " + network.banks().size() + ", счетов " + network.accounts().size()
                    + ", кредитов " + network.loans().size() + ".");
            return 1;
        }));
        node.then(Commands.literal("loans").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
            var network = KingdomBankNetwork.get(ctx.getSource().getServer());
            long day = ctx.getSource().getServer().overworld().getDayTime() / 24000L;
            int shown = 0;
            for (var loan : network.loans().values()) {
                if (shown++ >= 12) break;
                reply(ctx.getSource(), "Кредит " + loan.id() + " | банк " + loan.bankId()
                        + " | заёмщик " + loan.borrower()
                        + " | остаток " + loan.outstanding() + " из " + loan.principalCopper()
                        + " | проценты " + BankLedger.interestDue(loan, day)
                        + " | " + loan.status());
            }
            if (shown == 0) reply(ctx.getSource(), "Кредитов нет.");
            return 1;
        }));
        node.then(Commands.literal("journal").then(Commands.argument("lines", IntegerArgumentType.integer(1, 50))
                .executes(ctx -> {
                    if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                    KingdomBankNetwork.get(ctx.getSource().getServer())
                            .operations(IntegerArgumentType.getInteger(ctx, "lines"))
                            .forEach(line -> reply(ctx.getSource(), line));
                    return 1;
                })));
        var grantLoan = Commands.literal("grant")
                .then(Commands.argument("town", StringArgumentType.word())
                        .then(Commands.argument("client", StringArgumentType.word())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 1000000))
                                        .then(Commands.argument("interest", IntegerArgumentType.integer(0, 10000))
                                                .then(Commands.argument("days", IntegerArgumentType.integer(1, 3650))
                                                        .executes(ctx -> grant(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "town"),
                                                                StringArgumentType.getString(ctx, "client"),
                                                                IntegerArgumentType.getInteger(ctx, "amount"),
                                                                IntegerArgumentType.getInteger(ctx, "interest"),
                                                                IntegerArgumentType.getInteger(ctx, "days"))))))));
        var repayLoan = Commands.literal("repay")
                .then(Commands.argument("loan", StringArgumentType.word())
                        .then(Commands.argument("amount", IntegerArgumentType.integer(1, 1000000))
                                .executes(ctx -> repay(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "loan"),
                                        IntegerArgumentType.getInteger(ctx, "amount")))));
        var defaultLoan = Commands.literal("default")
                .then(Commands.argument("loan", StringArgumentType.word())
                        .executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            ServerPlayer operator = player(ctx.getSource());
                            if (operator == null) return refuse(ctx.getSource(), "Команда доступна только в игре.");
                            var status = KingdomBankLoanService.defaultLoan(operator,
                                    StringArgumentType.getString(ctx, "loan"));
                            reply(ctx.getSource(), "Кредит: " + status);
                            return status == KingdomBankLoanService.Status.DEFAULTED ? 1 : 0;
                        }));
        node.then(Commands.literal("loan").then(grantLoan).then(repayLoan).then(defaultLoan));
        node.then(Commands.literal("exchange")
                .then(Commands.argument("from", StringArgumentType.word())
                        .then(Commands.argument("to", StringArgumentType.word())
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 1000))
                                        .executes(ctx -> exchange(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "from"),
                                                StringArgumentType.getString(ctx, "to"),
                                                IntegerArgumentType.getInteger(ctx, "count")))))));
        var failPreview = Commands.literal("preview")
                .then(Commands.argument("bank", StringArgumentType.word())
                        .executes(ctx -> failPreview(ctx.getSource(), StringArgumentType.getString(ctx, "bank"))));
        var failExecute = Commands.argument("bank", StringArgumentType.word())
                .then(Commands.argument("code", StringArgumentType.word())
                        .executes(ctx -> failBank(ctx.getSource(), StringArgumentType.getString(ctx, "bank"),
                                StringArgumentType.getString(ctx, "code"))));
        node.then(Commands.literal("fail").then(failPreview).then(failExecute));
        return node;
    }

    private static ServerPlayer player(CommandSourceStack source) {
        // The console has no player of its own: the operations that need one are
        // refused with a clear message instead of throwing.
        return source.getPlayer();
    }

    private static int grant(CommandSourceStack source, String townRaw, String clientRaw,
                             long amount, long interest, long days) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        UUID town = uuid(source, townRaw);
        UUID client = uuid(source, clientRaw);
        if (town == null || client == null) return 0;
        ServerPlayer operator = player(source);
        if (operator == null) return refuse(source, "Команда доступна только в игре.");
        var status = KingdomBankLoanService.grant(operator, town, client, amount, interest, days);
        reply(source, "Кредит: " + status);
        return status == KingdomBankLoanService.Status.GRANTED ? 1 : 0;
    }

    private static int repay(CommandSourceStack source, String loan, long amount) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        ServerPlayer operator = player(source);
        if (operator == null) return refuse(source, "Команда доступна только в игре.");
        var status = KingdomBankLoanService.repay(operator, loan, amount);
        reply(source, "Погашение: " + status);
        return status == KingdomBankLoanService.Status.REPAID ? 1 : 0;
    }

    private static int exchange(CommandSourceStack source, String fromRaw, String toRaw, long count) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        MoneyDenomination from = denomination(fromRaw);
        MoneyDenomination to = denomination(toRaw);
        if (from == null || to == null) return refuse(source, "Номиналы: copper, silver, gold.");
        ServerPlayer operator = player(source);
        if (operator == null) return refuse(source, "Команда доступна только в игре.");
        var status = KingdomBankLoanService.exchange(operator, from, to, count);
        reply(source, "Обмен: " + status);
        return status == KingdomBankLoanService.Status.EXCHANGED ? 1 : 0;
    }

    private static MoneyDenomination denomination(String raw) {
        if (raw == null) return null;
        return switch (raw.toLowerCase(java.util.Locale.ROOT)) {
            case "copper", "медная", "медь" -> MoneyDenomination.COPPER;
            case "silver", "серебряная", "серебро" -> MoneyDenomination.SILVER;
            case "gold", "золотая", "золото" -> MoneyDenomination.GOLD;
            default -> null;
        };
    }

    private static int failPreview(CommandSourceStack source, String bankId) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        var network = KingdomBankNetwork.get(source.getServer());
        var bank = network.banks().get(bankId);
        if (bank == null) return refuse(source, "Такого банка нет.");
        long claims = BankLedger.customerClaims(network.state(), bankId);
        prepare(source, "bank-fail:" + bankId, "объявить банк " + bankId + " банкротом: требования клиентов "
                + claims + " медных, реальный резерв " + bank.reserveCopper()
                + "; клиенты потеряют часть вкладов, и никакие новые деньги не появятся.");
        return 1;
    }

    private static int failBank(CommandSourceStack source, String bankId, String code) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        if (!confirmed(source, "bank-fail:" + bankId, code)) return 0;
        ServerPlayer operator = player(source);
        if (operator == null) return refuse(source, "Команда доступна только в игре.");
        var status = KingdomBankLoanService.failBank(operator, bankId);
        reply(source, "Банкротство банка: " + status);
        return status == KingdomBankLoanService.Status.BANK_FAILED ? 1 : 0;
    }

    // ------------------------------------------------------------------ mint

    private static LiteralArgumentBuilder<CommandSourceStack> mint() {
        var node = Commands.literal("mint");
        node.then(Commands.literal("stats").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
            var data = KingdomMintData.get(ctx.getSource().getServer());
            reply(ctx.getSource(), "Монетный двор Avalon: лимит " + data.dailyCap()
                    + " медных, сегодня выпущено " + data.mintedToday()
                    + ", всего " + data.totalMintedValue() + ", слитков сожжено " + data.totalConsumedIngots()
                    + ", куплено слитков " + data.totalPurchasedIngots() + " на " + data.totalPurchasedCopper()
                    + " медных. Номиналы: " + KingdomBankNetwork.denominations() + ".");
            return 1;
        }));
        node.then(Commands.literal("block").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
            ServerPlayer operator = player(ctx.getSource());
            if (operator == null) return refuse(ctx.getSource(), "Команда доступна только в игре.");
            var stack = new ItemStack(KingdomAvalonMintBlock.MINT_ITEM.get());
            if (!operator.getInventory().add(stack)) {
                return refuse(ctx.getSource(), "В инвентаре нет места для блока монетного двора.");
            }
            journal(ctx.getSource(), "mint block given to " + operator.getUUID());
            reply(ctx.getSource(), "Блок монетного двора выдан.");
            return 1;
        }));
        return node;
    }

    // ------------------------------------------------------------------ npc

    private static LiteralArgumentBuilder<CommandSourceStack> npc() {
        var node = Commands.literal("npc");
        node.then(Commands.literal("list").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
            var registry = KingdomNpcData.get(ctx.getSource().getServer());
            int shown = 0;
            for (var worker : registry.workers.values()) {
                if (shown++ >= 15) break;
                reply(ctx.getSource(), "NPC #" + worker.id + " | " + worker.job + " | заказ " + worker.order
                        + " | " + (worker.employer == null ? "свободный" : worker.employer)
                        + " | " + worker.settlement + " | " + worker.mineStatus
                        + " | uuid " + worker.entityId
                        + (worker.workplaceId == null || worker.workplaceId.isBlank()
                            ? "" : " | предприятие " + worker.workplaceId));
            }
            reply(ctx.getSource(), "Всего NPC: " + registry.workers.size() + ".");
            return 1;
        }));
        node.then(Commands.literal("job")
                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .then(Commands.argument("job", StringArgumentType.word())
                                .executes(ctx -> {
                                    if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                    var registry = KingdomNpcData.get(ctx.getSource().getServer());
                                    var worker = registry.workers.get(IntegerArgumentType.getInteger(ctx, "id"));
                                    if (worker == null) return refuse(ctx.getSource(), "Такого NPC нет.");
                                    String job = StringArgumentType.getString(ctx, "job");
                                    // Only a registered profession may be written into the save data.
                                    if (!KingdomProfessionPolicy.known(job))
                                        return refuse(ctx.getSource(), "Неизвестная профессия: " + job + ".");
                                    String previous = worker.job;
                                    worker.job = KingdomProfessionPolicy.normalizeJob(job);
                                    registry.setDirty();
                                    // The career of the resident keeps every step of it, also after a
                                    // change of the profession by the owner.
                                    var server = ctx.getSource().getServer();
                                    KingdomResidentDevelopment.get(server).recordCareer(worker.entityId,
                                            server.overworld().getDayTime() / 24000L, worker.job, enterpriseOf(worker));
                                    journal(ctx.getSource(), "npc job #" + worker.id + " " + previous + " -> " + worker.job);
                                    reply(ctx.getSource(), "Профессия NPC #" + worker.id + ": " + previous + " -> " + worker.job + ".");
                                    return 1;
                                }))));
        node.then(Commands.literal("work")
                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .then(Commands.argument("enterprise", StringArgumentType.word())
                                .then(Commands.argument("job", StringArgumentType.word())
                                        .executes(ctx -> {
                                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                            int id = IntegerArgumentType.getInteger(ctx, "id");
                                            UUID enterprise = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "enterprise"));
                                            if (enterprise == null) return 0;
                                            String job = StringArgumentType.getString(ctx, "job");
                                            var result = KingdomAdminSetup.hire(ctx.getSource().getServer(),
                                                    ctx.getSource().getLevel(), id, enterprise, job);
                                            journal(ctx.getSource(), "npc work #" + id + " " + enterprise + " " + job);
                                            reply(ctx.getSource(), result.message());
                                            return result.ok() ? 1 : 0;
                                        })))));
        node.then(Commands.literal("meal")
                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .then(Commands.literal("reset").executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            var registry = KingdomNpcData.get(ctx.getSource().getServer());
                            var worker = registry.workers.get(IntegerArgumentType.getInteger(ctx, "id"));
                            if (worker == null) return refuse(ctx.getSource(), "Такого NPC нет.");
                            // The meal of the day is a real record of the settlement:
                            // the reset only says that this resident has not eaten yet.
                            worker.lastMealDay = -1;
                            registry.setDirty();
                            reply(ctx.getSource(), "Учёт трапезы NPC #" + worker.id
                                    + " сброшен: сегодня он ещё не ел.");
                            return 1;
                        }))));
        node.then(Commands.literal("home")
                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .then(Commands.literal("clear").executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            int id = IntegerArgumentType.getInteger(ctx, "id");
                            var server = ctx.getSource().getServer();
                            var registry = KingdomNpcData.get(server);
                            var worker = registry.workers.get(id);
                            if (worker == null) return refuse(ctx.getSource(), "Такого NPC нет.");
                            var level = ctx.getSource().getLevel();
                            var storage = KingdomResidentHomeStorage.get(server);
                            storage.unbind(worker.entityId);
                            // The place of the resident is free again: the capacity
                            // of a house is never lost by the release of a resident.
                            ru.projectkingdom.housing.KingdomHousingService.releaseFormerHome(
                                    server, level, worker, null);
                            if (level.getEntity(worker.entityId) instanceof net.minecraft.world.entity.npc.Villager resident)
                                KingdomResidentHome.forgetBed(worker, resident);
                            else {
                                worker.hasHome = false;
                                worker.homeX = 0; worker.homeY = 0; worker.homeZ = 0;
                            }
                            worker.hasHome = false;
                            worker.homeIsTemporary = false;
                            registry.setDirty();
                            journal(ctx.getSource(), "npc home #" + id + " clear");
                            reply(ctx.getSource(), "Житель #" + id + " остался без жилья: кровать и личный сундук освобождены.");
                            return 1;
                        }))));
        node.then(Commands.literal("property")
                .then(Commands.argument("uuid", StringArgumentType.word())
                        .executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            UUID owner = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "uuid"));
                            if (owner == null) return 0;
                            var registry = KingdomNpcData.get(ctx.getSource().getServer());
                            var worker = registry.workers.values().stream()
                                    .filter(candidate -> candidate.entityId.equals(owner)).findFirst().orElse(null);
                            if (worker != null) {
                                reply(ctx.getSource(), "Имущество NPC #" + worker.id + ": профессия " + worker.job
                                        + ", заказ " + worker.order + ", наниматель " + worker.employer
                                        + ", поселение " + worker.settlement + ", добыто " + worker.fieldHarvested
                                        + ", состояние добычи: " + worker.mineStatus
                                        + ", кошелёк " + KingdomNpcCareerPolicy.physicalSavings(worker) + " мед."
                                        + " (" + purse(worker) + ")"
                                        + ", жильё: " + housing(ctx.getSource().getServer(), worker)
                                        + ", сумка: " + (worker.physicalBag ? "своя" : "нет")
                                        + ", сытость " + worker.hunger + ", жажда " + worker.thirst
                                        + ", энергия " + worker.energy
                                        + ", груз предприятия: " + cargo(worker));
                                return 1;
                            }
                            var civics = KingdomCivicsData.get(ctx.getSource().getServer());
                            var town = civics.townOf(owner);
                            reply(ctx.getSource(), "Имущество игрока " + owner + ": город "
                                    + (town == null ? "нет" : town.name()) + ", личный счёт "
                                    + KingdomBankBridge.personalBalance(ctx.getSource().getServer(), owner)
                                    + " медных.");
                            return 1;
                        })));
        // The real hunger of a resident: the owner puts the resident into the
        // path of hunger with the true need of Townstead, not with a fiction.
        node.then(Commands.literal("hunger")
                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .then(Commands.argument("value", IntegerArgumentType.integer(0, 100))
                                .executes(ctx -> {
                                    if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                    int id = IntegerArgumentType.getInteger(ctx, "id");
                                    var server = ctx.getSource().getServer();
                                    var worker = KingdomNpcData.get(server).workers.get(id);
                                    if (worker == null) return refuse(ctx.getSource(), "Такого NPC нет.");
                                    int value = IntegerArgumentType.getInteger(ctx, "value");
                                    for (var level : server.getAllLevels()) {
                                        if (!worker.dimension.equals(level.dimension().location().toString())) continue;
                                        if (level.getEntity(worker.entityId) instanceof net.minecraft.world.entity.npc.Villager resident
                                                && ru.projectkingdom.npc.compat.KingdomTownsteadNutrition.setHunger(resident, value)) {
                                            reply(ctx.getSource(), "Сытость NPC #" + id + ": " + value
                                                    + " (настоящая потребность Townstead).");
                                            return 1;
                                        }
                                    }
                                    return refuse(ctx.getSource(), "Жителя нет в мире или у него нет настоящей потребности.");
                                }))));
        // The wage of a resident: the debt, the real coins and the first check
        // that stops the payment. Only the owner of the game sees the reason.
        node.then(Commands.literal("wage")
                .then(Commands.argument("uuid", StringArgumentType.word())
                        .executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            UUID resident = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "uuid"));
                            if (resident == null) return 0;
                            var registry = KingdomNpcData.get(ctx.getSource().getServer());
                            var worker = registry.workers.values().stream()
                                    .filter(candidate -> candidate.entityId.equals(resident)).findFirst().orElse(null);
                            if (worker == null) return refuse(ctx.getSource(), "Такого жителя нет.");
                            reply(ctx.getSource(), "Зарплата NPC #" + worker.id + ": "
                                    + KingdomEnterprisePayrollData.get(ctx.getSource().getServer())
                                            .wageDiagnosis(ctx.getSource().getServer(), worker));
                            return 1;
                        })));
        return node;
    }

    /** The enterprise of a worker as an identifier, null when it has none. */
    private static UUID enterpriseOf(KingdomNpcData.Worker worker) {
        if (worker == null || worker.workplaceId == null) return null;
        try { return UUID.fromString(worker.workplaceId); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    /** The real coins and goods of the purse of a resident. */
    private static String purse(KingdomNpcData.Worker worker) {
        if (worker == null || worker.wagePurse == null || worker.wagePurse.isEmpty()) return "пусто";
        StringBuilder text = new StringBuilder();
        for (var stack : worker.wagePurse) {
            if (stack == null || stack.isEmpty()) continue;
            if (text.length() > 0) text.append(", ");
            text.append(KingdomResidentInventory.itemId(stack)).append(" x").append(stack.getCount());
        }
        return text.length() == 0 ? "пусто" : text.toString();
    }

    /**
     * The goods of the enterprise that the resident really carries.
     *
     * <p>The record survives the restart of the server, so the operator sees the
     * same cargo before and after the restart.</p>
     */
    private static String cargo(KingdomNpcData.Worker worker) {
        if (worker == null || worker.enterpriseCargo == null || worker.enterpriseCargo.isEmpty()) return "пусто";
        StringBuilder text = new StringBuilder();
        for (var held : worker.enterpriseCargo) {
            if (held == null) continue;
            if (text.length() > 0) text.append(", ");
            text.append(held.itemId()).append(" x").append(held.count());
        }
        return text.length() == 0 ? "пусто" : text.toString();
    }

    /** The home of a resident: a real house, a bunk of the tavern or nothing. */
    private static String housing(net.minecraft.server.MinecraftServer server, KingdomNpcData.Worker worker) {
        if (worker == null || !worker.hasHome) return "нет";
        String place = worker.homeIsTemporary ? "койка таверны" : "дом";
        String bed = worker.homeX + ", " + worker.homeY + ", " + worker.homeZ;
        var binding = server == null ? null
                : ru.projectkingdom.npc.KingdomResidentHomeStorage.get(server).binding(worker.entityId);
        String chest = binding == null ? "сундука нет"
                : "сундук " + binding.chest().getX() + ", " + binding.chest().getY() + ", " + binding.chest().getZ();
        return place + " " + bed + ", " + chest;
    }

    // ------------------------------------------------------------------ enterprise

    private static LiteralArgumentBuilder<CommandSourceStack> enterprise() {
        var node = Commands.literal("enterprise");
        node.then(Commands.literal("list").executes(ctx -> {
            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
            var data = KingdomEnterpriseData.get(ctx.getSource().getServer());
            for (var firm : data.all())
                reply(ctx.getSource(), "Предприятие " + firm.id() + " | " + firm.name()
                        + " | владелец " + firm.owner() + " | касса " + firm.cash()
                        + " | уровень " + KingdomEnterpriseTierData.get(ctx.getSource().getServer()).tierOf(firm.id())
                        + " | ядро: " + coreState(data.core(firm.id())));
            return 1;
        }));
        node.then(Commands.literal("tier")
                .then(Commands.argument("id", StringArgumentType.word())
                        .executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            UUID id = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "id"));
                            if (id == null) return 0;
                            var tiers = KingdomEnterpriseTierData.get(ctx.getSource().getServer());
                            reply(ctx.getSource(), "Уровень предприятия " + id + ": " + tiers.tierOf(id)
                                    + "; лимиты уровня: " + tiers.limitsOf(tiers.tierOf(id))
                                    + "; требования: " + tiers.requirementsFor(tiers.tierOf(id)));
                            return 1;
                        })));
        var tierSet = Commands.literal("tier-set")
                .then(Commands.argument("tier", StringArgumentType.word())
                        .then(Commands.argument("workplaces", IntegerArgumentType.integer(0, 500))
                                .then(Commands.argument("zone", IntegerArgumentType.integer(0, 256))
                                        .then(Commands.argument("storage", IntegerArgumentType.integer(0, 1000))
                                                .then(Commands.argument("equipment", IntegerArgumentType.integer(0, 500))
                                                        .then(Commands.argument("trades", IntegerArgumentType.integer(0, 100))
                                                                .executes(ctx -> {
                                                                    if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                                                    EnterpriseTier tier = EnterpriseTier.byName(StringArgumentType.getString(ctx, "tier"));
                                                                    if (tier == null) return refuse(ctx.getSource(), "Уровень: SMALL, MEDIUM, LARGE.");
                                                                    var limits = new KingdomEnterpriseTierData.Limits(
                                                                            IntegerArgumentType.getInteger(ctx, "workplaces"),
                                                                            IntegerArgumentType.getInteger(ctx, "zone"),
                                                                            IntegerArgumentType.getInteger(ctx, "storage"),
                                                                            IntegerArgumentType.getInteger(ctx, "equipment"),
                                                                            IntegerArgumentType.getInteger(ctx, "trades"));
                                                                    var tiers = KingdomEnterpriseTierData.get(ctx.getSource().getServer());
                                                                    boolean ok = tiers.setLimits(tier, limits);
                                                                    journal(ctx.getSource(), "enterprise tier limits " + tier + " " + limits);
                                                                    reply(ctx.getSource(), ok
                                                                            ? "Лимиты уровня " + tier + " обновлены: " + limits
                                                                            : "Не удалось обновить лимиты уровня.");
                                                                    return ok ? 1 : 0;
                                                                })))))));
        node.then(tierSet);
        node.then(Commands.literal("upgrade")
                .then(Commands.argument("id", StringArgumentType.word())
                        .executes(ctx -> {
                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                            UUID id = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "id"));
                            if (id == null) return 0;
                            var status = KingdomEnterpriseTierData.get(ctx.getSource().getServer())
                                    .upgrade(ctx.getSource().getServer(), id, actor(ctx.getSource()));
                            journal(ctx.getSource(), "enterprise upgrade " + id + " " + status);
                            reply(ctx.getSource(), KingdomEnterpriseTierData.message(status));
                            return status == KingdomEnterpriseTierData.UpgradeStatus.GRANTED ? 1 : 0;
                        })));
        // A real enterprise with a real core on the land of its owner.
        node.then(Commands.literal("found")
                .then(Commands.argument("kind", StringArgumentType.word())
                        .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                                        .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                                .then(Commands.argument("owner", StringArgumentType.word())
                                                        .executes(ctx -> {
                                                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                                            var kind = KingdomAdminSetup.kind(StringArgumentType.getString(ctx, "kind"));
                                                            if (kind == null)
                                                                return refuse(ctx.getSource(), "Вид предприятия: "
                                                                        + String.join(", ", kindNames()) + ".");
                                                            UUID owner = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "owner"));
                                                            if (owner == null) return 0;
                                                            var pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                                                                    IntegerArgumentType.getInteger(ctx, "y"),
                                                                    IntegerArgumentType.getInteger(ctx, "z"));
                                                            var result = KingdomAdminSetup.found(ctx.getSource().getServer(),
                                                                    ctx.getSource().getLevel(), kind, pos, owner);
                                                            journal(ctx.getSource(), "enterprise found " + kind.id() + " " + pos.toShortString() + " " + owner);
                                                            reply(ctx.getSource(), result.message());
                                                            return result.ok() ? 1 : 0;
                                                        })))))));
        // The real storages of an enterprise.
        node.then(Commands.literal("storage")
                .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("role", StringArgumentType.word())
                                .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                        .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                                        .executes(ctx -> {
                                                            if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                                            UUID id = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "id"));
                                                            if (id == null) return 0;
                                                            var role = storageRole(StringArgumentType.getString(ctx, "role"));
                                                            if (role == null)
                                                                return refuse(ctx.getSource(), "Роль склада: raw или finished.");
                                                            var pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"),
                                                                    IntegerArgumentType.getInteger(ctx, "y"),
                                                                    IntegerArgumentType.getInteger(ctx, "z"));
                                                            var result = KingdomAdminSetup.storage(ctx.getSource().getServer(),
                                                                    ctx.getSource().getLevel(), id, role, pos);
                                                            journal(ctx.getSource(), "enterprise storage " + id + " " + role + " " + pos.toShortString());
                                                            reply(ctx.getSource(), result.message());
                                                            return result.ok() ? 1 : 0;
                                                        })))))));
        // Real coins in the till of the enterprise.
        node.then(Commands.literal("fund")
                .then(Commands.argument("id", StringArgumentType.word())
                        .then(Commands.argument("copper", IntegerArgumentType.integer(1, 1000000))
                                .executes(ctx -> {
                                    if (!admin(ctx.getSource())) return refuse(ctx.getSource(), "Нет полномочий.");
                                    UUID id = uuid(ctx.getSource(), StringArgumentType.getString(ctx, "id"));
                                    if (id == null) return 0;
                                    var result = KingdomAdminSetup.fund(ctx.getSource().getServer(),
                                            ctx.getSource().getLevel(), id,
                                            IntegerArgumentType.getInteger(ctx, "copper"));
                                    journal(ctx.getSource(), "enterprise fund " + id + " " + IntegerArgumentType.getInteger(ctx, "copper"));
                                    reply(ctx.getSource(), result.message());
                                    return result.ok() ? 1 : 0;
                                }))));
        return node;
    }

    /** The placeable kinds of the enterprises for the help of the operator. */
    private static java.util.List<String> kindNames() {
        var names = new java.util.ArrayList<String>();
        for (var kind : ru.projectkingdom.enterprise.EnterpriseKind.placeableKinds()) names.add(kind.id());
        return names;
    }

    /** The role of a storage of an enterprise, null when it is unknown. */
    private static ru.projectkingdom.enterprise.EnterpriseBindingRole storageRole(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "raw", "сырьё", "сырье" -> ru.projectkingdom.enterprise.EnterpriseBindingRole.RAW_STORAGE;
            case "finished", "продукция", "готовое" -> ru.projectkingdom.enterprise.EnterpriseBindingRole.FINISHED_STORAGE;
            default -> null;
        };
    }

    /** The state of the core of an enterprise: the work of the residents needs it. */
    private static String coreState(ru.projectkingdom.enterprise.EnterpriseCoreBinding core) {
        if (core == null) return "нет";
        if (!core.active()) return "приостановлено";
        return "активно " + core.dimension() + " " + BlockPos.of(core.packedPos()).toShortString();
    }

    // ------------------------------------------------------------------ world

    private static LiteralArgumentBuilder<CommandSourceStack> world() {
        var node = Commands.literal("world");

        var teleportEnterprise = Commands.literal("enterprise")
                .then(Commands.argument("id", StringArgumentType.word())
                        .executes(ctx -> teleportEnterprise(ctx.getSource(),
                                StringArgumentType.getString(ctx, "player"),
                                StringArgumentType.getString(ctx, "id"))));
        var teleportNpc = Commands.literal("npc")
                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .executes(ctx -> teleportNpc(ctx.getSource(),
                                StringArgumentType.getString(ctx, "player"),
                                IntegerArgumentType.getInteger(ctx, "id"))));
        node.then(Commands.literal("teleport")
                .then(Commands.argument("player", StringArgumentType.word())
                        .then(teleportEnterprise)
                        .then(teleportNpc)));

        node.then(Commands.literal("diagnose")
                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                        .executes(ctx -> diagnose(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "id")))));

        var preview = Commands.literal("preview")
                .then(Commands.argument("player", StringArgumentType.word())
                        .then(Commands.argument("item", StringArgumentType.word())
                                .then(Commands.argument("count", IntegerArgumentType.integer(1, 2304))
                                        .executes(ctx -> resourcePreview(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "item"),
                                                IntegerArgumentType.getInteger(ctx, "count"))))));
        var grant = Commands.argument("player", StringArgumentType.word())
                .then(Commands.argument("item", StringArgumentType.word())
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 2304))
                                .then(Commands.argument("code", StringArgumentType.word())
                                        .executes(ctx -> resourceGrant(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "player"),
                                                StringArgumentType.getString(ctx, "item"),
                                                IntegerArgumentType.getInteger(ctx, "count"),
                                                StringArgumentType.getString(ctx, "code"))))));
        node.then(Commands.literal("resource").then(preview).then(grant));
        return node;
    }

    private static int teleportEnterprise(CommandSourceStack source, String playerName, String idRaw) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        ServerPlayer target = source.getServer().getPlayerList().getPlayerByName(playerName);
        if (target == null) return refuse(source, "Игрок не в игре.");
        UUID id = uuid(source, idRaw);
        if (id == null) return 0;
        var core = KingdomEnterpriseData.get(source.getServer()).core(id);
        if (core == null) return refuse(source, "У предприятия нет блока ядра.");
        for (var level : source.getServer().getAllLevels()) {
            if (!level.dimension().location().toString().equals(core.dimension())) continue;
            BlockPos pos = BlockPos.of(core.packedPos());
            target.teleportTo(level, pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D, 0.0F, 0.0F);
            journal(source, "teleport " + target.getUUID() + " to enterprise " + id);
            reply(source, "Игрок телепортирован к ядру предприятия.");
            return 1;
        }
        return refuse(source, "Измерение предприятия не загружено.");
    }

    private static int teleportNpc(CommandSourceStack source, String playerName, int id) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        ServerPlayer target = source.getServer().getPlayerList().getPlayerByName(playerName);
        if (target == null) return refuse(source, "Игрок не в игре.");
        var worker = KingdomNpcData.get(source.getServer()).workers.get(id);
        if (worker == null) return refuse(source, "Такого NPC нет.");
        for (var level : source.getServer().getAllLevels()) {
            var entity = level.getEntity(worker.entityId);
            if (entity == null) continue;
            target.teleportTo(level, entity.getX(), entity.getY(), entity.getZ(), 0.0F, 0.0F);
            journal(source, "teleport " + target.getUUID() + " to npc #" + id);
            reply(source, "Игрок телепортирован к NPC #" + id + ".");
            return 1;
        }
        return refuse(source, "NPC не найден в загруженном мире.");
    }

    private static int diagnose(CommandSourceStack source, int id) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        var worker = KingdomNpcData.get(source.getServer()).workers.get(id);
        if (worker == null) return refuse(source, "Такого NPC нет.");
        for (var level : source.getServer().getAllLevels()) {
            if (!worker.dimension.equals(level.dimension().location().toString())) continue;
            var entity = level.getEntity(worker.entityId);
            if (!(entity instanceof net.minecraft.world.entity.npc.Villager resident)) continue;
            var status = KingdomNpcWorkDiagnostics.forWorker(level, resident, worker);
            reply(source, "NPC #" + id + ": " + status.message()
                    + (status.warning() ? " (предупреждение)" : ""));
            return 1;
        }
        return refuse(source, "NPC не найден в загруженном мире.");
    }

    private static int resourcePreview(CommandSourceStack source, String playerName, String itemRaw, int count) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        var item = item(source, itemRaw);
        if (item == null) return 0;
        prepare(source, "resource:" + playerName + ":" + itemRaw + ":" + count,
                "выдать " + count + "× " + item.getDescription().getString() + " игроку " + playerName
                        + ". Это создаёт предметы в мире, и операция попадёт в журнал администрации.");
        return 1;
    }

    private static int resourceGrant(CommandSourceStack source, String playerName, String itemRaw,
                                     int count, String code) {
        if (!admin(source)) return refuse(source, "Нет полномочий.");
        if (!confirmed(source, "resource:" + playerName + ":" + itemRaw + ":" + count, code)) return 0;
        ServerPlayer target = source.getServer().getPlayerList().getPlayerByName(playerName);
        if (target == null) return refuse(source, "Игрок должен быть в игре.");
        var item = item(source, itemRaw);
        if (item == null) return 0;
        var stack = new ItemStack(item, count);
        if (!target.getInventory().add(stack)) {
            return refuse(source, "В инвентаре игрока нет места.");
        }
        journal(source, "resource grant " + count + "x " + itemRaw + " to " + target.getUUID());
        reply(source, "Выдано " + count + "× " + item.getDescription().getString()
                + ". Операция записана в журнал администрации.");
        return 1;
    }

    private static net.minecraft.world.item.Item item(CommandSourceStack source, String raw) {
        var id = net.minecraft.resources.ResourceLocation.tryParse(raw);
        if (id == null || !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(id)) {
            refuse(source, "Неизвестный предмет: " + raw + ".");
            return null;
        }
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id);
        if (item == Items.AIR) {
            refuse(source, "Неизвестный предмет: " + raw + ".");
            return null;
        }
        return item;
    }
}
