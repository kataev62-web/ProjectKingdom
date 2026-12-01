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
 * keeps working after a restart. Right clicking it opens the land actions of the parcel it is
 * bound to. The binding is stored in the world data, so the sign always refers to the same
 * parcel even when its owner changes. A sign outside any plot stays an ordinary sign and can
 * still be edited.
 */
public final class KingdomLandSignHandler {
    @SubscribeEvent
    public void onRightClick(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var state = event.getLevel().getBlockState(event.getPos());
        if (!state.is(BlockTags.STANDING_SIGNS) && !state.is(BlockTags.WALL_SIGNS)) return;
        String dimension = event.getLevel().dimension().location().toString();
        int bx = event.getPos().getX(), by = event.getPos().getY(), bz = event.getPos().getZ();
        var bindings = KingdomLandSignBindings.get(player.getServer());
        var binding = bindings.bindingFor(dimension, bx, by, bz);
        if (binding == null) {
            int x = bx >> 4, z = bz >> 4;
            var plot = KingdomCivicsData.get(player.getServer()).plot(dimension, x, z);
            if (plot == null) return; // an ordinary sign outside every city plot
            binding = bindings.bind(dimension, bx, by, bz, x, z, plot.town());
        }
        if (binding == null) return;
        if (!KingdomLandSignMenu.open(player, binding)) return;
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }
}
