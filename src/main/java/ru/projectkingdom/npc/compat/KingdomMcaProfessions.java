package ru.projectkingdom.npc.compat;

import com.google.common.collect.ImmutableSet;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import ru.projectkingdom.npc.KingdomNpcMod;

/** Real profession identities, without vanilla POI acquisition or emerald offers. */
public final class KingdomMcaProfessions {
    private KingdomMcaProfessions() {}
    private static final DeferredRegister<VillagerProfession> PROFESSIONS =
            DeferredRegister.create(ForgeRegistries.VILLAGER_PROFESSIONS, KingdomNpcMod.MOD_ID);
    private static final Map<String, RegistryObject<VillagerProfession>> JOBS = new LinkedHashMap<>();
    static {
        for (String job : new String[]{"miner", "lumberjack", "builder", "geologist", "warehouse", "courier", "merchant", "baker", "potter", "weaver", "tanner"}) {
            JOBS.put(job, PROFESSIONS.register(job, () -> new VillagerProfession(job,
                    holder -> false, holder -> false, ImmutableSet.of(), ImmutableSet.of(), null)));
        }
    }
    public static void register(IEventBus bus) { PROFESSIONS.register(bus); }
    public static VillagerProfession forJob(String job) {
        RegistryObject<VillagerProfession> value = JOBS.get(job);
        return value != null && value.isPresent() ? value.get() : VillagerProfession.NONE;
    }
}
