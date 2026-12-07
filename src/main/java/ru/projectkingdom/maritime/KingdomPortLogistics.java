package ru.projectkingdom.maritime;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import ru.projectkingdom.npc.KingdomPhysicalCash;

/** Player-driven Small Ships freight operations; cargo and payment remain physical. */
public final class KingdomPortLogistics {
    private static final long MAX_FEE = 1_000_000L;
    private KingdomPortLogistics() {}

    public static Entity registeredShipNear(ServerPlayer player, KingdomPortBlockEntity port, int radius) {
        KingdomMaritimeData data = KingdomMaritimeData.get(player.getServer());
        return player.serverLevel().getEntitiesOfClass(Entity.class, new AABB(port.getBlockPos()).inflate(radius),
                entity -> entity instanceof Container && entity.getClass().getName().startsWith("com.talhanation.smallships."))
                .stream().filter(entity -> player.getUUID().equals(data.vesselOwner(entity.getUUID())))
                .min(java.util.Comparator.comparingDouble(entity -> entity.distanceToSqr(port.getBlockPos().getX()+.5,
                        port.getBlockPos().getY()+.5, port.getBlockPos().getZ()+.5))).orElse(null);
    }

    public static void registerNearby(ServerPlayer player, KingdomPortBlockEntity port) {
        Entity ship = unregisteredShipNear(player, port, 12);
        if (ship == null) {
            player.sendSystemMessage(Component.literal("[Порт] Рядом нет незарегистрированного грузового судна Small Ships.")); return;
        }
        boolean registered = KingdomMaritimeData.get(player.getServer()).register(ship.getUUID(), player.getUUID());
        player.sendSystemMessage(Component.literal(registered
                ? "[Порт] Судно зарегистрировано на транспортное предприятие."
                : "[Порт] Регистрация не выполнена: судно уже учтено."));
    }

    private static Entity unregisteredShipNear(ServerPlayer player, KingdomPortBlockEntity port, int radius) {
        KingdomMaritimeData data = KingdomMaritimeData.get(player.getServer());
        return player.serverLevel().getEntitiesOfClass(Entity.class, new AABB(port.getBlockPos()).inflate(radius),
                entity -> entity instanceof Container && entity.getClass().getName().startsWith("com.talhanation.smallships."))
                .stream().filter(entity -> data.vesselOwner(entity.getUUID()) == null)
                .min(java.util.Comparator.comparingDouble(entity -> entity.distanceToSqr(port.getBlockPos().getX()+.5,
                        port.getBlockPos().getY()+.5, port.getBlockPos().getZ()+.5))).orElse(null);
    }

    public static void transferAtPort(ServerPlayer player, KingdomPortBlockEntity port) {
        if (player == null || port == null || !port.canView(player)) return;
        Entity entity = registeredShipNear(player, port, 6);
        if (entity == null) { player.sendSystemMessage(Component.literal("[Порт] Поставьте своё зарегистрированное грузовое судно рядом.")); return; }
        Container ship = (Container) entity;
        KingdomMaritimeData data = KingdomMaritimeData.get(player.getServer());
        KingdomMaritimeData.Shipment shipment = data.shipment(entity.getUUID());
        String key = port.key();
        if (shipment == null) {
            if (!port.canManage(player)) { player.sendSystemMessage(Component.literal("[Порт] Погрузка доступна только управляющему исходным портом.")); return; }
            loadAtOrigin(player, port, entity.getUUID(), ship, data, key); return;
        }
        if (shipment.destination().equals(key) && port.canView(player)) {
            unloadAtDestination(player, port, entity.getUUID(), ship, shipment, data, key); return;
        }
        player.sendSystemMessage(Component.literal("[Порт] На судне уже числится незавершённый рейс к другому порту."));
    }

    private static void loadAtOrigin(ServerPlayer player, KingdomPortBlockEntity port, UUID vessel, Container ship,
                                     KingdomMaritimeData data, String source) {
        String destinationKey = data.destinationForSource(source);
        KingdomMaritimeData.PortInfo destination = destinationKey == null ? null : data.port(destinationKey);
        if (destination == null) { player.sendSystemMessage(Component.literal("[Порт] Сначала настройте маршрут в разделе «Маршруты».")); return; }
        KingdomCargoTransfer.Transfer plan = KingdomCargoTransfer.planAll(port, ship);
        if (plan.count() == 0) { player.sendSystemMessage(Component.literal("[Порт] Нет груза, который помещается на судно.")); return; }
        long fee;
        try { fee = Math.addExact(port.portFee(), Math.multiplyExact((long) port.farePerStack(), plan.manifest().size())); }
        catch (ArithmeticException ex) { player.sendSystemMessage(Component.literal("[Порт] Тариф превышает допустимую сумму.")); return; }
        long arrivalFee = destination.portFee();
        if (fee > MAX_FEE || arrivalFee > MAX_FEE) { player.sendSystemMessage(Component.literal("[Порт] Сбор превышает лимит одной операции.")); return; }
        if (!data.beginShipment(vessel, player.getUUID(), source, fee, arrivalFee)) {
            player.sendSystemMessage(Component.literal("[Порт] Рейс не создан: проверьте владельца судна и маршрут.")); return;
        }
        if (fee > 0 && !KingdomPhysicalCash.deposit(player, port.cashbox(), fee)) {
            data.cancelShipment(vessel, player.getUUID());
            player.sendSystemMessage(Component.literal("[Порт] Не хватает средств в кошельке или в кассе нет места.")); return;
        }
        data.markOriginFeePaid(vessel, player.getUUID(), player.serverLevel().getGameTime());
        KingdomCargoTransfer.Transfer loaded = KingdomCargoTransfer.transferAll(port, ship);
        if (loaded.count() == 0) {
            // A server-thread preflight and transfer have identical inputs. Fail closed if a mod mutates the inventory mid-click.
            player.sendSystemMessage(Component.literal("[Порт] Груз не перемещён после оплаты; рейс оставлен для сверки.")); return;
        }
        data.setShipmentManifest(vessel, player.getUUID(), loaded.manifest());
        player.sendSystemMessage(Component.literal("[Порт] Оплачено " + fee + " медных монет. Физический груз отправлен; пункт прибытия: " + shortPos(destinationKey) + "."));
    }

    private static void unloadAtDestination(ServerPlayer player, KingdomPortBlockEntity port, UUID vessel, Container ship,
                                            KingdomMaritimeData.Shipment shipment, KingdomMaritimeData data, String key) {
        if (!shipment.originPaid() || shipment.manifest().isEmpty()) {
            player.sendSystemMessage(Component.literal("[Порт] У рейса нет подтверждённого манифеста; выгрузка заблокирована.")); return;
        }
        if (!shipment.arrivalPaid()) {
            if (shipment.arrivalFee() > 0 && !KingdomPhysicalCash.deposit(player, port.cashbox(), shipment.arrivalFee())) {
                player.sendSystemMessage(Component.literal("[Порт] Для получения груза требуется оплатить портовый сбор " + shipment.arrivalFee() + " медных монет.")); return;
            }
            if (!data.markArrivalFeePaid(vessel, player.getUUID(), key, player.serverLevel().getGameTime())) {
                player.sendSystemMessage(Component.literal("[Порт] Сбор уже отмечен или рейс изменился; повторная оплата заблокирована.")); return;
            }
        }
        KingdomCargoTransfer.Transfer unloaded = KingdomCargoTransfer.transferManifest(ship, port, shipment.manifest());
        data.setShipmentManifest(vessel, player.getUUID(), unloaded.manifest());
        if (unloaded.manifest().isEmpty() && data.finishShipment(vessel, player.getUUID(), key))
            player.sendSystemMessage(Component.literal("[Порт] Груз доставлен. Оплата и выгрузка отражены в истории финансов."));
        else player.sendSystemMessage(Component.literal("[Порт] Часть груза осталась на борту: освободите место на складе и повторите выгрузку."));
    }

    private static String shortPos(String key) { int split = key.lastIndexOf('|'); return split < 0 ? key : key.substring(split + 1); }
}
