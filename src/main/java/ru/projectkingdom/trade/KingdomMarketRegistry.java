package ru.projectkingdom.trade;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import ru.projectkingdom.npc.KingdomNpcMod;

/**
 * Registry of the market block, its item and its block entity.
 *
 * <p>The market is a real place: a block with a real owner, a real goods
 * warehouse, a real cashbox and a real history of operations.
 */
public final class KingdomMarketRegistry {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, KingdomNpcMod.MOD_ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, KingdomNpcMod.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, KingdomNpcMod.MOD_ID);

    public static final RegistryObject<Block> MARKET = BLOCKS.register("market", KingdomMarketBlock::new);
    public static final RegistryObject<Item> MARKET_ITEM =
            ITEMS.register("market", () -> new BlockItem(MARKET.get(), new Item.Properties()));

    public static final RegistryObject<BlockEntityType<KingdomMarketBlockEntity>> MARKET_ENTITY =
            ENTITIES.register("market", () -> BlockEntityType.Builder
                    .of(KingdomMarketBlockEntity::new, MARKET.get()).build(null));

    private KingdomMarketRegistry() {}

    public static void register() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
    }
}
