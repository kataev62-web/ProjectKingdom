package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * The mint of Avalon as a real block of the world (task #09, §3).
 *
 * <p>The block is the physical interface of the one server mint of Avalon. It owns no
 * money of its own: the recipes, the daily cap, the treasury and the journal live in
 * {@link KingdomMintData}, and every change of value goes through
 * {@link KingdomMintService}, which burns real TFC metal and moves real coins.
 *
 * <p>Only the administration of the server may work with the mint. A player without the
 * administration role is told so and nothing is read or written.
 */
public final class KingdomAvalonMintBlock extends Block {
    private static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, KingdomNpcMod.MOD_ID);
    private static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, KingdomNpcMod.MOD_ID);

    public static final RegistryObject<Block> MINT = BLOCKS.register("avalon_mint", KingdomAvalonMintBlock::new);
    public static final RegistryObject<Item> MINT_ITEM =
            ITEMS.register("avalon_mint", () -> new BlockItem(MINT.get(), new Item.Properties()));

    public static void register() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(bus);
        ITEMS.register(bus);
    }

    private KingdomAvalonMintBlock() {
        super(BlockBehaviour.Properties.of().mapColor(MapColor.GOLD).strength(3.0f).requiresCorrectToolForDrops());
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                  InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;
        // The mint is a server enterprise of Avalon: the administration alone works with it.
        if (!KingdomMintService.isServerAdmin(serverPlayer)) {
            serverPlayer.sendSystemMessage(Component.literal(
                    "[Монетный двор] Работать с монетным двором может только администрация сервера."));
            return InteractionResult.CONSUME;
        }
        KingdomAvalonMintMenu.open(serverPlayer);
        return InteractionResult.CONSUME;
    }

    @Override
    public boolean isPathfindable(BlockState state, BlockGetter level, net.minecraft.core.BlockPos pos,
                                  net.minecraft.world.level.pathfinder.PathComputationType type) {
        return false;
    }
}
