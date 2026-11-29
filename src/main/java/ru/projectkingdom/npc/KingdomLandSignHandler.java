package ru.projectkingdom.npc;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * A sign in a plot is the land desk of that plot.
 *
 * <p>The sign is a real block of the world: it is placed by a player, it stays there and it
 * keeps working after a restart. Right clicking it opens the land actions of the chunk it
 * stands in. A sign outside any plot stays an ordinary sign and can still be edited.
 */
public final class KingdomLandSignHandler {
    @SubscribeEvent
    public void onRightClick(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var state = event.getLevel().getBlockState(event.getPos());
        if (!state.is(BlockTags.STANDING_SIGNS) && !state.is(BlockTags.WALL_SIGNS)) return;
        String dimension = event.getLevel().dimension().location().toString();
        int x = event.getPos().getX() >> 4;
        int z = event.getPos().getZ() >> 4;
        if (!KingdomLandSignMenu.open(player, dimension, x, z)) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }
}
