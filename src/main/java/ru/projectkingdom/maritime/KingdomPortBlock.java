package ru.projectkingdom.maritime;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.AABB;

/** Player-operated port warehouse. Cargo remains ordinary physical ItemStacks. */
public final class KingdomPortBlock extends Block implements EntityBlock {
    public KingdomPortBlock() {
        super(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(4.0f).sound(SoundType.WOOD));
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new KingdomPortBlockEntity(pos, state);
    }
    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel && placer instanceof ServerPlayer player
                && level.getBlockEntity(pos) instanceof KingdomPortBlockEntity port) {
            port.bind(player.getUUID());
            if (stack.hasCustomHoverName()) port.rename(stack.getHoverName().getString(), player);
            KingdomMaritimeEvents.linkNearbyCurrentsHarbor((ServerLevel) level, pos, port);
        }
    }
    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                           InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!level.isClientSide && player instanceof ServerPlayer server
                && level.getBlockEntity(pos) instanceof KingdomPortBlockEntity port) {
            if (!port.canManage(server)) server.sendSystemMessage(Component.literal("[Порт] Доступ только владельцу порта."));
            else if (server.isShiftKeyDown()) handleLogistics(server, port);
            else port.open(server);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    private static void handleLogistics(ServerPlayer player, KingdomPortBlockEntity port) {
        KingdomMaritimeData data = KingdomMaritimeData.get(player.getServer());
        Entity ship = player.serverLevel().getEntitiesOfClass(Entity.class,
                new AABB(port.getBlockPos()).inflate(6), entity -> entity instanceof Container
                        && entity.getClass().getName().startsWith("com.talhanation.smallships."))
                .stream().filter(entity -> player.getUUID().equals(data.vesselOwner(entity.getUUID())))
                .findFirst().orElse(null);
        String key = port.key();
        if (ship == null) {
            boolean linked = data.selectOrLinkRoute(player.getUUID(), port.owner(), key);
            player.sendSystemMessage(Component.literal(linked
                    ? "[Порт] Торговый маршрут сохранён. Теперь загрузите судно у порта отправления."
                    : "[Порт] Порт выбран. Смените порт, чтобы задать пункт назначения маршрута."));
            return;
        }
        Container cargo = (Container) ship;
        KingdomMaritimeData.Shipment shipment = data.shipment(ship.getUUID());
        if (shipment == null) {
            if (data.destinationForSource(key) == null) {
                player.sendSystemMessage(Component.literal("[Порт] Для этого порта не задан маршрут отправления."));
                return;
            }
            String destination = data.destinationForSource(key);
            if (!data.beginShipment(ship.getUUID(), player.getUUID(), key)) {
                player.sendSystemMessage(Component.literal("[Порт] Нельзя начать отправку: проверьте маршрут и груз."));
                return;
            }
            KingdomCargoTransfer.Transfer transfer = KingdomCargoTransfer.transferAll(port, cargo);
            int moved = transfer.count();
            if (moved == 0) data.cancelShipment(ship.getUUID(), player.getUUID());
            else {
                data.setShipmentManifest(ship.getUUID(), player.getUUID(), transfer.manifest());
                player.sendSystemMessage(Component.literal("[Порт] Груз размещён на судне; доставка ожидает прибытия в " + shortPos(destination) + "."));
            }
            return;
        }
        if (!shipment.destination().equals(key)) {
            player.sendSystemMessage(Component.literal("[Порт] Это судно направляется в другой порт.")); return;
        }
        KingdomCargoTransfer.Transfer transfer = KingdomCargoTransfer.transferManifest(cargo, port, shipment.manifest());
        data.setShipmentManifest(ship.getUUID(), player.getUUID(), transfer.manifest());
        if (transfer.manifest().isEmpty() && data.finishShipment(ship.getUUID(), player.getUUID(), key))
            player.sendSystemMessage(Component.literal("[Порт] Груз физически выгружен. Маршрут завершён."));
        else player.sendSystemMessage(Component.literal("[Порт] Часть груза осталась на судне: освободите место на складе."));
    }
    private static String shortPos(String key) { int split = key.lastIndexOf('|'); return split < 0 ? key : key.substring(split + 1); }
    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock()) && level instanceof ServerLevel server
                && level.getBlockEntity(pos) instanceof KingdomPortBlockEntity port)
            Containers.dropContents(server, pos, port);
        super.onRemove(state, level, pos, next, moving);
    }
    @Override public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of(new ItemStack(this));
    }
}
