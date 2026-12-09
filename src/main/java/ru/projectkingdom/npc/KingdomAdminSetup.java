package ru.projectkingdom.npc;

import java.util.ArrayList;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import ru.projectkingdom.enterprise.EnterpriseActivation;
import ru.projectkingdom.enterprise.EnterpriseBindingRole;
import ru.projectkingdom.enterprise.EnterpriseCoreBlockEntity;
import ru.projectkingdom.enterprise.EnterpriseKind;
import ru.projectkingdom.enterprise.KingdomEnterpriseRegistry;
import ru.projectkingdom.trade.KingdomMarketData;
import ru.projectkingdom.trade.KingdomMarketRegistry;

/**
 * Console setup of the real enterprises, storages, contracts and markets.
 *
 * <p>Every operation of this class performs the same real steps that the owner
 * performs in the game: a core block stands on the land of its owner, the
 * storages are real containers on that land, the contract of the resident is a
 * live contract of the payroll and the market sells the goods that really lie
 * in its own warehouse. Nothing here invents goods, money or work.
 */
public final class KingdomAdminSetup {
    private KingdomAdminSetup() {}

    /** The result of one administrative setup step. */
    public record Result(boolean ok, String message) {
        public static Result yes(String message) { return new Result(true, message); }
        public static Result no(String message) { return new Result(false, message); }
    }

    /** The kind of an enterprise by its identifier, null when it is unknown. */
    public static EnterpriseKind kind(String id) {
        if (id == null || id.isBlank()) return null;
        for (EnterpriseKind kind : EnterpriseKind.placeableKinds())
            if (kind.id().equalsIgnoreCase(id.trim())) return kind;
        return null;
    }

    /**
     * Creates an enterprise with a real core block on the land of its owner.
     *
     * <p>The selection of the owner is restored: the new enterprise does not
     * become the active one of the owner and does not move anybody.
     */
    public static Result found(MinecraftServer server, ServerLevel level, EnterpriseKind kind,
                                BlockPos pos, UUID owner) {
        if (server == null || level == null || kind == null || pos == null || owner == null)
            return Result.no("Неверные данные предприятия.");
        if (!kind.placeable()) return Result.no("Вид «" + kind.id() + "» не ставится на землю.");
        var block = KingdomEnterpriseRegistry.block(kind);
        if (block == null) return Result.no("Нет блока ядра для вида «" + kind.id() + "».");
        if (!level.hasChunkAt(pos)) return Result.no("Чанк ядра не загружен.");
        var data = KingdomEnterpriseData.get(server);
        var land = KingdomTerritories.get(server);
        if (!land.canUse(level, pos, owner)) {
            // A free plot is claimed for the owner of the new enterprise; a
            // plot of somebody else is never taken.
            var holder = land.owner(level, pos);
            if (holder == null) {
                if (!land.claim(level, pos, owner))
                    return Result.no("Участок ядра не закреплён за владельцем " + owner + ".");
            } else if (!holder.equals(owner)) {
                var civic = KingdomCivicsData.get(server);
                String dimension = level.dimension().location().toString();
                if (!owner.equals(civic.plotOwner(dimension, pos.getX() >> 4, pos.getZ() >> 4)))
                    return Result.no("Участок ядра принадлежит другому владельцу " + holder + ".");
            }
        }
        var previous = data.owned(owner);
        var firm = data.create(owner, kind.defaultPrefix() + " " + (data.ownedAll(owner).size() + 1), kind);
        if (firm == null) return Result.no("Предприятие не создано: предел владения достигнут.");
        // The core block really stands in the world and really owns the enterprise.
        level.setBlock(pos, block.get().defaultBlockState(), 3);
        var activation = data.activateCore(owner, firm.id(), kind,
                level.dimension().location().toString(), pos.asLong());
        if (activation != EnterpriseActivation.ACTIVATED) {
            data.suspendCore(owner, firm.id(), level.dimension().location().toString(), pos.asLong());
            return Result.no("Ядро не активировано: " + activation + ".");
        }
        if (level.getBlockEntity(pos) instanceof EnterpriseCoreBlockEntity core)
            core.bind(firm.id(), owner, kind);
        if (previous != null) data.select(owner, previous.id());
        return Result.yes("Предприятие «" + firm.name() + "» (" + kind.id() + "): " + firm.id()
                + " | владелец " + owner + " | ядро " + pos.toShortString());
    }

    /**
     * Binds a real container as the raw or the finished storage of an enterprise.
     *
     * <p>The container must stand on the land of the owner of the enterprise and
     * must not belong to another enterprise.
     */
    public static Result storage(MinecraftServer server, ServerLevel level, UUID enterprise,
                                  EnterpriseBindingRole role, BlockPos pos) {
        if (server == null || level == null || enterprise == null || role == null || pos == null)
            return Result.no("Неверные данные склада.");
        if (role == EnterpriseBindingRole.CASHBOX)
            return Result.no("Касса — это настоящие монеты в самом блоке ядра.");
        var data = KingdomEnterpriseData.get(server);
        var firm = data.find(enterprise);
        if (firm == null) return Result.no("Предприятие не найдено.");
        if (!level.hasChunkAt(pos)) return Result.no("Чанк склада не загружен.");
        var container = KingdomContainerAccess.resolve(level, pos);
        if (container == null) return Result.no("Это не контейнер.");
        var land = KingdomTerritories.get(server);
        if (!land.canUse(level, pos, firm.owner())) {
            // A free plot is claimed for the owner of the enterprise; a plot of
            // somebody else is never taken.
            var holder = land.owner(level, pos);
            if (holder != null && !holder.equals(firm.owner()))
                return Result.no("Склад не стоит на земле владельца предприятия.");
            if (holder == null && !land.claim(level, pos, firm.owner()))
                return Result.no("Участок склада не закреплён за владельцем предприятия.");
        }
        if (!data.bindStorage(firm.owner(), enterprise, role,
                level.dimension().location().toString(), pos))
            return Result.no("Склад уже занят другой привязкой.");
        String roleName = role == EnterpriseBindingRole.RAW_STORAGE ? "raw" : "finished";
        if (!land.register(level, pos, firm.owner(), roleName))
            return Result.no("Роль склада не зарегистрирована на земле владельца.");
        return Result.yes(role.title() + " предприятия " + enterprise + ": " + pos.toShortString());
    }

    /**
     * Puts real coins into the till of the core of an enterprise.
     *
     * <p>The same physical coins that the owner deposits at the counter: the
     * ledger of the enterprise follows the coins in the till.
     */
    public static Result fund(MinecraftServer server, ServerLevel level, UUID enterprise, long copper) {
        if (server == null || level == null || enterprise == null)
            return Result.no("Неверные данные кассы.");
        var data = KingdomEnterpriseData.get(server);
        var firm = data.find(enterprise);
        if (firm == null) return Result.no("Предприятие не найдено.");
        if (!data.depositCoins(level, enterprise, copper))
            return Result.no("Монеты не положены: нет активного ядра или места в кассе.");
        return Result.yes("В кассу предприятия " + enterprise + " положено " + copper + " медных.");
    }

    /**
     * Hires a resident into an enterprise with a real profession.
     *
     * <p>The resident keeps one employer at a time: the previous contract of
     * the resident is closed by its own owner before the new one is concluded.
     */
    public static Result hire(MinecraftServer server, ServerLevel level, int npcId,
                               UUID enterprise, String job) {
        if (server == null || level == null || enterprise == null)
            return Result.no("Неверные данные найма.");
        var data = KingdomEnterpriseData.get(server);
        var firm = data.find(enterprise);
        if (firm == null) return Result.no("Предприятие не найдено.");
        var core = data.core(enterprise);
        if (core == null || !core.active()) return Result.no("Ядро предприятия не активно.");
        if (!core.dimension().equals(level.dimension().location().toString()))
            return Result.no("Ядро предприятия в другом измерении.");
        var registry = KingdomNpcData.get(server);
        var worker = registry.workers.get(npcId);
        if (worker == null) return Result.no("Житель не найден.");
        if (worker.ageYears < 18) return Result.no("Житель несовершеннолетний.");
        if (!worker.dimension.equals(level.dimension().location().toString()))
            return Result.no("Житель работает в другом измерении.");
        String profession = KingdomProfessionPolicy.normalizeJob(job);
        if (!KingdomProfessionPolicy.known(profession))
            return Result.no("Неизвестная профессия: " + job + ".");
        var kind = data.kind(enterprise);
        if (!KingdomNpcQuickSetup.compatible(profession, kind))
            return Result.no("Профессия «" + profession + "» не работает в предприятии «"
                    + kind.title() + "».");
        // The resident works for one enterprise at a time.
        var payroll = KingdomEnterprisePayrollData.get(server);
        for (var old : new ArrayList<>(payroll.all())) {
            if (!old.worker().equals(worker.entityId) || !old.active()) continue;
            if (old.enterprise().equals(enterprise)) continue;
            var previous = data.find(old.enterprise());
            if (previous == null) continue;
            if (!payroll.dismiss(server, previous.owner(), old.enterprise(), worker.entityId))
                return Result.no("Прежний договор не закрыт: " + previous.name() + ".");
        }
        var land = KingdomTerritories.get(server);
        BlockPos center = BlockPos.of(core.packedPos());
        BlockPos source = storageOf(data, level, enterprise, EnterpriseBindingRole.RAW_STORAGE);
        BlockPos destination = storageOf(data, level, enterprise, EnterpriseBindingRole.FINISHED_STORAGE);
        if (source == null)
            source = KingdomNpcQuickSetup.storage(level, data, enterprise, firm.owner(), center,
                    EnterpriseBindingRole.RAW_STORAGE, null);
        if (destination == null)
            destination = KingdomNpcQuickSetup.storage(level, data, enterprise, firm.owner(), center,
                    EnterpriseBindingRole.FINISHED_STORAGE, source);
        if (source == null || destination == null || source.equals(destination))
            return Result.no("У предприятия нет двух разных складов: сырьё и продукция.");
        if (!KingdomNpcQuickSetup.register(level, data, enterprise, firm.owner(), source, "raw",
                EnterpriseBindingRole.RAW_STORAGE)
                || !KingdomNpcQuickSetup.register(level, data, enterprise, firm.owner(), destination,
                        "finished", EnterpriseBindingRole.FINISHED_STORAGE))
            return Result.no("Склады заняты другой ролью или предприятием.");
        // The real station of the profession.
        BlockPos station = null;
        if (KingdomNpcDuty.kind(profession) == KingdomNpcDuty.Kind.WORKSHOP)
            station = KingdomNpcQuickSetup.workstation(level, profession, center, firm.owner());
        else if (KingdomNpcDuty.needsStation(profession))
            station = center;
        if (station == null && KingdomNpcDuty.needsStation(profession))
            return Result.no("Для профессии «" + profession + "» нет подходящего станка рядом с ядром.");
        if (station != null) {
            if (!land.register(level, station, firm.owner(), "workstation"))
                return Result.no("Станок не закреплён за землёй владельца.");
        } else {
            // A field, delivery or construction profession works at its own
            // real site: the mine, the farm, the forest or the construction
            // project. Its own station of the previous work is kept.
            station = worker.hasWorkstation
                ? new BlockPos(worker.workX, worker.workY, worker.workZ) : null;
        }
        if (!payroll.hire(server, firm.owner(), enterprise, worker.entityId, Math.max(1, worker.dailyWage)))
            return Result.no("Не удалось оформить трудовой договор.");
        worker.job = profession;
        worker.employer = firm.owner();
        worker.workplaceId = enterprise.toString();
        worker.hasSource = true;
        worker.sourceX = source.getX(); worker.sourceY = source.getY(); worker.sourceZ = source.getZ();
        worker.hasDestination = true;
        worker.destX = destination.getX(); worker.destY = destination.getY(); worker.destZ = destination.getZ();
        worker.hasWorkstation = station != null;
        if (station != null) {
            worker.workX = station.getX(); worker.workY = station.getY(); worker.workZ = station.getZ();
        }
        worker.order = "work";
        worker.contractPaused = false;
        worker.autonomousIntent = "CONTINUE_ASSIGNED_JOB";
        registry.setDirty();
        KingdomResidentDevelopment.get(server).recordCareer(worker.entityId,
                server.overworld().getDayTime() / 24000L, profession, enterprise);
        return Result.yes("Житель #" + npcId + " " + worker.name + ": " + profession
                + " | предприятие «" + firm.name() + "» " + enterprise
                + " | сырьё " + source.toShortString()
                + " | продукция " + destination.toShortString()
                + " | станок " + station.toShortString()
                + " | кошелёк " + KingdomNpcCareerPolicy.physicalSavings(worker) + " мед.");
    }

    /** The real container of a bound storage of an enterprise. */
    private static BlockPos storageOf(KingdomEnterpriseData data, ServerLevel level,
                                      UUID enterprise, EnterpriseBindingRole role) {
        var binding = data.storageBinding(enterprise, role);
        if (binding == null) return null;
        if (!binding.dimension().equals(level.dimension().location().toString())) return null;
        if (!level.hasChunkAt(binding.pos())) return null;
        if (KingdomContainerAccess.resolve(level, binding.pos()) == null) return null;
        return binding.pos();
    }

    /**
     * Creates a real market with a real block and a real record.
     */
    public static Result foundMarket(MinecraftServer server, ServerLevel level, BlockPos pos,
                                     UUID owner, long price) {
        if (server == null || level == null || pos == null || owner == null)
            return Result.no("Неверные данные рынка.");
        if (price < 1 || price > 100000) return Result.no("Цена вне диапазона 1..100000.");
        if (!level.hasChunkAt(pos)) return Result.no("Чанк рынка не загружен.");
        var data = KingdomMarketData.get(server);
        var market = data.create(level.dimension().location().toString(), pos, owner);
        if (market == null) return Result.no("Рынок не создан: достигнут предел рынков.");
        market.priceCopper = price;
        level.setBlock(pos, KingdomMarketRegistry.MARKET.get().defaultBlockState(), 3);
        if (level.getBlockEntity(pos) instanceof ru.projectkingdom.trade.KingdomMarketBlockEntity core)
            core.bind(market.id, owner);
        data.setDirty();
        return Result.yes("Рынок " + market.id + " | владелец " + owner
                + " | цена " + price + " мед. | " + pos.toShortString());
    }

    /**
     * Binds the goods warehouse or the cashbox of a market.
     */
    public static Result bindMarket(MinecraftServer server, ServerLevel level, UUID marketId,
                                     boolean cashbox, BlockPos pos) {
        if (server == null || level == null || marketId == null || pos == null)
            return Result.no("Неверные данные привязки рынка.");
        var data = KingdomMarketData.get(server);
        var market = data.market(marketId);
        if (market == null) return Result.no("Рынок не найден.");
        if (!market.dimension.equals(level.dimension().location().toString()))
            return Result.no("Рынок в другом измерении.");
        if (!level.hasChunkAt(pos)) return Result.no("Чанк склада не загружен.");
        if (KingdomContainerAccess.resolve(level, pos) == null) return Result.no("Это не контейнер.");
        if (cashbox) market.cashbox = pos.immutable();
        else market.warehouse = pos.immutable();
        data.setDirty();
        return Result.yes((cashbox ? "Касса рынка " : "Склад товаров рынка ") + marketId
                + ": " + pos.toShortString());
    }

    /**
     * Lists the goods that really lie in the warehouse of the market.
     */
    public static Result listMarketGoods(MinecraftServer server, ServerLevel level, UUID marketId,
                                          String itemId, int count) {
        if (server == null || level == null || marketId == null || itemId == null)
            return Result.no("Неверные данные товара.");
        if (count < 1 || count > 2304) return Result.no("Количество вне диапазона 1..2304.");
        var data = KingdomMarketData.get(server);
        var market = data.market(marketId);
        if (market == null) return Result.no("Рынок не найден.");
        if (!market.dimension.equals(level.dimension().location().toString()))
            return Result.no("Рынок в другом измерении.");
        if (market.warehouse == null) return Result.no("У рынка нет склада товаров.");
        var id = ResourceLocation.tryParse(itemId);
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id))
            return Result.no("Неизвестный предмет: " + itemId + ".");
        Item item = BuiltInRegistries.ITEM.get(id);
        if (item == net.minecraft.world.item.Items.AIR)
            return Result.no("Неизвестный предмет: " + itemId + ".");
        Container warehouse = KingdomContainerAccess.resolve(level, market.warehouse);
        if (warehouse == null) return Result.no("Склад товаров рынка не загружен.");
        int present = 0;
        for (int slot = 0; slot < warehouse.getContainerSize(); slot++) {
            ItemStack stack = warehouse.getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) present += stack.getCount();
        }
        if (present < count)
            return Result.no("На складе рынка только " + present + " шт. «" + itemId + "».");
        market.list(id.toString(), count);
        data.setDirty();
        return Result.yes("Рынок " + marketId + " выставил " + count + " шт. «" + id + "» по цене "
                + market.priceCopper + " мед.");
    }
}
