package ru.projectkingdom.trade;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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

/**
 * The market block: a real trading place of the Kingdom.
 *
 * <p>The block owns nothing by itself. It points at a market of
 * {@link KingdomMarketData} that has a real owner, a real goods warehouse, a
 * real cashbox, a price and a history. The block is only the place where the
 * market stands.
 */
public final class KingdomMarketBlock extends Block implements EntityBlock {
    public KingdomMarketBlock() {
        super(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5f).sound(SoundType.WOOD));
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new KingdomMarketBlockEntity(pos, state);
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                                      LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!(level instanceof ServerLevel server) || !(placer instanceof ServerPlayer player)) return;
        var data = KingdomMarketData.get(server.getServer());
        var market = data.create(level.dimension().location().toString(), pos, player.getUUID());
        if (market == null) {
            player.sendSystemMessage(Component.literal("[Рынок] Рынок не зарегистрирован: достигнут предел рынков."));
            return;
        }
        if (level.getBlockEntity(pos) instanceof KingdomMarketBlockEntity core)
            core.bind(market.id, player.getUUID());
        player.sendSystemMessage(Component.literal(
                "[Рынок] Рынок размещён. Shift+ПКМ по рынку — привязка склада и кассы."));
    }

    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                           InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer server)) return InteractionResult.PASS;
        if (player.isShiftKeyDown() && player.getItemInHand(hand).isEmpty()) {
            KingdomMarketService.beginBinding(server, pos);
            return InteractionResult.CONSUME;
        }
        KingdomMarketMenu.open(server, pos);
        return InteractionResult.CONSUME;
    }

    @Override public void onRemove(BlockState state, Level level, BlockPos pos, BlockState next, boolean moving) {
        if (!state.is(next.getBlock()) && level instanceof ServerLevel server
                && level.getBlockEntity(pos) instanceof KingdomMarketBlockEntity core
                && core.marketId() != null) {
            KingdomMarketData.get(server.getServer()).remove(core.marketId());
        }
        super.onRemove(state, level, pos, next, moving);
    }

    @Override public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        // The market survives as a plain block; its record dies with the block.
        return List.of(new ItemStack(this));
    }
}
