package ru.projectkingdom.life;

import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import ru.projectkingdom.npc.KingdomNpcMod;

/** Registry for player-operated clinics, temples, and military hospitals. */
public final class KingdomLifeRegistry {
    public enum Kind { CLINIC, TEMPLE, MILITARY_HOSPITAL }
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, KingdomNpcMod.MOD_ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, KingdomNpcMod.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, KingdomNpcMod.MOD_ID);
    public static final RegistryObject<Block> CLINIC = BLOCKS.register("clinic", () -> new KingdomLifeInstitutionBlock(Kind.CLINIC));
    public static final RegistryObject<Block> TEMPLE = BLOCKS.register("temple", () -> new KingdomLifeInstitutionBlock(Kind.TEMPLE));
    public static final RegistryObject<Block> MILITARY_HOSPITAL = BLOCKS.register("military_hospital", () -> new KingdomLifeInstitutionBlock(Kind.MILITARY_HOSPITAL));
    public static final RegistryObject<Item> CLINIC_ITEM = ITEMS.register("clinic", () -> new BlockItem(CLINIC.get(), new Item.Properties()));
    public static final RegistryObject<Item> TEMPLE_ITEM = ITEMS.register("temple", () -> new BlockItem(TEMPLE.get(), new Item.Properties()));
    public static final RegistryObject<Item> MILITARY_HOSPITAL_ITEM = ITEMS.register("military_hospital", () -> new BlockItem(MILITARY_HOSPITAL.get(), new Item.Properties()));
    public static final RegistryObject<Item> BANDAGE = ITEMS.register("bandage", () -> new Item(new Item.Properties().stacksTo(64)));
    public static final RegistryObject<BlockEntityType<KingdomLifeInstitutionEntity>> ENTITY = ENTITIES.register("life_institution",
            () -> BlockEntityType.Builder.of(KingdomLifeInstitutionEntity::new,
                    CLINIC.get(), TEMPLE.get(), MILITARY_HOSPITAL.get()).build(null));
    private KingdomLifeRegistry() {}
    public static void register() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(bus); ITEMS.register(bus); ENTITIES.register(bus);
    }
}
