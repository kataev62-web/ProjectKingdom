package ru.projectkingdom.maritime;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.inventory.MenuType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import ru.projectkingdom.npc.KingdomNpcMod;

/** Registries for player operated maritime logistics. */
public final class KingdomPortRegistry {
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, KingdomNpcMod.MOD_ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, KingdomNpcMod.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, KingdomNpcMod.MOD_ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, KingdomNpcMod.MOD_ID);
    public static final RegistryObject<Block> PORT = BLOCKS.register("port", KingdomPortBlock::new);
    public static final RegistryObject<Item> PORT_ITEM = ITEMS.register("port", () -> new BlockItem(PORT.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<KingdomPortBlockEntity>> ENTITY = ENTITIES.register("port",
            () -> BlockEntityType.Builder.of(KingdomPortBlockEntity::new, PORT.get()).build(null));
    public static final RegistryObject<MenuType<KingdomPortMenu>> MENU = MENUS.register("port",
            () -> IForgeMenuType.create(KingdomPortMenu::new));

    private KingdomPortRegistry() {}
    public static void register() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(bus); ITEMS.register(bus); ENTITIES.register(bus); MENUS.register(bus);
    }
}
