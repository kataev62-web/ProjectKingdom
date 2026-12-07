package ru.projectkingdom.housing;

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

/** Registry of the residential block: the house, its item, entity and menu. */
public final class KingdomHousingRegistry {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, KingdomNpcMod.MOD_ID);
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, KingdomNpcMod.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, KingdomNpcMod.MOD_ID);
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, KingdomNpcMod.MOD_ID);

    public static final RegistryObject<Block> HOUSE = BLOCKS.register("house", KingdomHousingBlock::new);
    public static final RegistryObject<Item> HOUSE_ITEM = ITEMS.register("house",
            () -> new BlockItem(HOUSE.get(), new Item.Properties()));
    public static final RegistryObject<BlockEntityType<KingdomHousingBlockEntity>> ENTITY =
            ENTITIES.register("house", () -> BlockEntityType.Builder
                    .of(KingdomHousingBlockEntity::new, HOUSE.get()).build(null));
    public static final RegistryObject<MenuType<KingdomHousingMenu>> MENU =
            MENUS.register("house", () -> IForgeMenuType.create(KingdomHousingMenu::new));

    private KingdomHousingRegistry() {}

    public static void register() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        MENUS.register(bus);
    }
}
