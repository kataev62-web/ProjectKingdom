package ru.projectkingdom.maritime;

import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/** Optional integrations are detected at runtime, so either maritime mod remains optional. */
public final class KingdomMaritimeEvents {
    @SubscribeEvent
    public void protectPort(BlockEvent.BreakEvent event) {
        if (event.getLevel().getBlockEntity(event.getPos()) instanceof KingdomPortBlockEntity port
                && port.owner() != null && !port.owner().equals(event.getPlayer().getUUID())) {
            event.setCanceled(true);
            event.getPlayer().displayClientMessage(Component.literal("[Порт] Разобрать порт может только его владелец."), true);
        }
    }

    @SubscribeEvent
    public void registerSmallShip(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND || !event.getEntity().isShiftKeyDown()) return;
        if (!(event.getEntity() instanceof ServerPlayer player) || !(event.getTarget() instanceof Container)) return;
        Entity ship = event.getTarget();
        if (!ship.getClass().getName().startsWith("com.talhanation.smallships.")) return;
        KingdomPortBlockEntity port = nearestOwnedPort(player, ship.blockPosition(), 12);
        if (port == null) {
            player.sendSystemMessage(Component.literal("[Порт] Для регистрации подойдите к своему порту (12 блоков)."));
        } else {
            KingdomMaritimeData data = KingdomMaritimeData.get(player.getServer());
            UUID oldOwner = data.vesselOwner(ship.getUUID());
            if (oldOwner == null && data.register(ship.getUUID(), player.getUUID()))
                player.sendSystemMessage(Component.literal("[Порт] Судно зарегистрировано. Его инвентарь остаётся физическим инвентарём Small Ships."));
            else if (player.getUUID().equals(oldOwner))
                player.sendSystemMessage(Component.literal("[Порт] Это судно уже зарегистрировано вами."));
            else player.sendSystemMessage(Component.literal("[Порт] Судно уже принадлежит другому владельцу."));
        }
        event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        event.setCanceled(true);
    }

    private static KingdomPortBlockEntity nearestOwnedPort(Player player, BlockPos center, int radius) {
        if (!(player.level() instanceof ServerLevel level)) return null;
        KingdomPortBlockEntity nearest = null;
        double best = (double) radius * radius;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = -radius; x <= radius; x++) for (int y = -radius; y <= radius; y++) for (int z = -radius; z <= radius; z++) {
            cursor.set(center.getX() + x, center.getY() + y, center.getZ() + z);
            if (!level.hasChunkAt(cursor)) continue;
            if (level.getBlockEntity(cursor) instanceof KingdomPortBlockEntity port && port.canManage(player)) {
                double distance = cursor.distToCenterSqr(center.getX() + .5, center.getY() + .5, center.getZ() + .5);
                if (distance < best) { best = distance; nearest = port; }
            }
        }
        return nearest;
    }

    /** Mirror ownership into Currents of Trade's own harbor when both blocks are adjacent. */
    static void linkNearbyCurrentsHarbor(ServerLevel level, BlockPos portPos, KingdomPortBlockEntity port) {
        if (port.owner() == null) return;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = -3; x <= 3; x++) for (int y = -2; y <= 2; y++) for (int z = -3; z <= 3; z++) {
            cursor.set(portPos.getX()+x, portPos.getY()+y, portPos.getZ()+z);
            if (!level.hasChunkAt(cursor)) continue;
            var entity = level.getBlockEntity(cursor);
            if (entity == null || !entity.getClass().getName().equals("com.lexovian.currentsoftrade.block.entity.AnchorPointBlockEntity")) continue;
            try {
                Method setOwner = entity.getClass().getMethod("setOwnerUUID", UUID.class);
                setOwner.invoke(entity, port.owner());
                Method setName = entity.getClass().getMethod("setHarborName", String.class);
                setName.invoke(entity, port.portName());
                entity.setChanged();
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // Currents versions without this optional API retain their native harbor state.
            }
        }
    }

    /** Feed the selected Kingdom route into Currents' native saved harbor destination, when that API exists. */
    static void mirrorCurrentsRoute(ServerPlayer actor, String sourceKey, String destinationKey) {
        if (actor == null || sourceKey == null || destinationKey == null) return;
        MinecraftServer server = actor.getServer();
        if (server == null) return;
        KingdomPortBlockEntity source = resolvePort(server, sourceKey);
        KingdomPortBlockEntity destination = resolvePort(server, destinationKey);
        if (source == null || destination == null) return;
        for (ServerLevel level : server.getAllLevels()) {
            BlockPos sourcePos = source.getBlockPos();
            for (int x=-3; x<=3; x++) for (int y=-2; y<=2; y++) for (int z=-3; z<=3; z++) {
                BlockPos anchorPos = sourcePos.offset(x,y,z);
                if (!level.dimension().equals(source.getLevel().dimension()) || !level.hasChunkAt(anchorPos)) continue;
                var anchor = level.getBlockEntity(anchorPos);
                if (anchor == null || !anchor.getClass().getName().equals("com.lexovian.currentsoftrade.block.entity.AnchorPointBlockEntity")) continue;
                try {
                    Method setDestination = anchor.getClass().getMethod("setSavedDestination", BlockPos.class,
                            String.class, java.util.List.class);
                    setDestination.invoke(anchor, destination.getBlockPos(), destination.portName(), java.util.List.of());
                    anchor.setChanged();
                } catch (ReflectiveOperationException | LinkageError ignored) {
                    // CoT remains optional; Kingdom's persisted route continues to be authoritative.
                }
            }
        }
    }

    private static KingdomPortBlockEntity resolvePort(MinecraftServer server, String key) {
        int separator = key.lastIndexOf('|');
        if (separator <= 0) return null;
        try {
            net.minecraft.resources.ResourceLocation dimensionId = new net.minecraft.resources.ResourceLocation(key.substring(0, separator));
            long packedPos = Long.parseLong(key.substring(separator + 1));
            for (ServerLevel level : server.getAllLevels()) {
                if (!level.dimension().location().equals(dimensionId)) continue;
                BlockPos pos = BlockPos.of(packedPos);
                if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof KingdomPortBlockEntity port) return port;
            }
        } catch (RuntimeException ignored) {
            // Stale or malformed route keys are left untouched in SavedData for diagnosis.
        }
        return null;
    }
}
