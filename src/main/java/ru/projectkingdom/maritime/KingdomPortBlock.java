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
        if (level instanceof ServerLevel server && placer instanceof ServerPlayer player
                && level.getBlockEntity(pos) instanceof KingdomPortBlockEntity port) {
            if (!port.bind(player)) {
                player.sendSystemMessage(Component.literal("[Порт] Не удалось зарегистрировать транспортное предприятие: проверьте лимит предприятий."));
                level.removeBlock(pos, false);
                return;
            }
            if (stack.hasCustomHoverName()) port.rename(stack.getHoverName().getString(), player);
            KingdomMaritimeEvents.linkNearbyCurrentsHarbor(server, pos, port);
        }
    }
    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                           InteractionHand hand, BlockHitResult hit) {
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (!level.isClientSide && player instanceof ServerPlayer server
                && level.getBlockEntity(pos) instanceof KingdomPortBlockEntity port) {
            if (!port.canView(server)) server.sendSystemMessage(Component.literal("[Порт] Порт закрыт для посетителей."));
            else if (server.isShiftKeyDown() && port.canManage(server)) handleLogistics(server, port);
            else port.open(server);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
    private static void handleLogistics(ServerPlayer player, KingdomPortBlockEntity port) {
        KingdomPortLogistics.transferAtPort(player, port);
    }
    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock()) && level instanceof ServerLevel server
                && level.getBlockEntity(pos) instanceof KingdomPortBlockEntity port) {
            Containers.dropContents(server, pos, port);
            Containers.dropContents(server, pos, port.cashbox());
        }
        super.onRemove(state, level, pos, next, moving);
    }
    @Override public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of(new ItemStack(this));
    }
}
