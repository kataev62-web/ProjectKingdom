package ru.projectkingdom.npc.compat;

import net.minecraft.world.entity.npc.Villager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import ru.projectkingdom.npc.KingdomNpcData;
import ru.projectkingdom.npc.KingdomProfessionPolicy;
import ru.projectkingdom.network.KingdomNetwork;
import ru.projectkingdom.network.KingdomMcaEmploymentPacket;
import net.minecraftforge.network.PacketDistributor;
import net.minecraft.world.entity.npc.VillagerProfession;
import ru.projectkingdom.npc.KingdomMcaAdapter;

/** Optional MCA presentation boundary; never changes relationships or chore/schedule state. */
public final class KingdomMcaEmployment {
    private KingdomMcaEmployment() {}
    private static final String EMPLOYED = "KingdomEmployment";
    public static void synchronize(Villager resident, KingdomNpcData.Worker worker) {
        // The temporary self-defence of a resident is not a trade: the profession
        // of the resident survives it and is shown unchanged.
        String job = KingdomProfessionPolicy.afterTemporaryDefense(worker.job);
        synchronize(resident, worker.employer != null && !"free".equals(worker.job), profession(job));
    }
    /** Resolve a real title only: a miner must never be displayed as a mason. */
    public static VillagerProfession profession(String job) {
        String id = switch (job == null ? "free" : job) {
            case "farmer" -> "minecraft:farmer";
            case "smith" -> "minecraft:toolsmith";
            case "guard" -> "mca:guard";
            case "miner", "lumberjack", "merchant", "builder", "geologist", "warehouse", "courier", "baker", "potter", "weaver", "tanner" -> "kingdomnpc:" + job;
            default -> "minecraft:none";
        };
        if (id.startsWith("kingdomnpc:")) return KingdomMcaProfessions.forJob(job);
        ResourceLocation key = new ResourceLocation(id);
        return BuiltInRegistries.VILLAGER_PROFESSION.containsKey(key)
                ? BuiltInRegistries.VILLAGER_PROFESSION.get(key) : VillagerProfession.NONE;
    }
    /** Call on contract changes and loaded worker ticks, including unemployed workers. */
    public static void synchronize(Villager resident, boolean employed, VillagerProfession profession) {
        if (!KingdomMcaAdapter.isResident(resident) || resident.level().isClientSide) return;
        boolean previousEmployment=employed(resident);
        var persistent=resident.getPersistentData();
        if(employed && !previousEmployment) {
            var prior=BuiltInRegistries.VILLAGER_PROFESSION.getKey(resident.getVillagerData().getProfession());
            if(prior!=null)persistent.putString("KingdomPriorProfession",prior.toString());
        }
        if(!employed && previousEmployment) {
            var current=BuiltInRegistries.VILLAGER_PROFESSION.getKey(resident.getVillagerData().getProfession());
            String assigned=persistent.getString("KingdomAssignedProfession");
            if(current!=null && (current.toString().equals(assigned)||"kingdomnpc".equals(current.getNamespace()))) {
                var prior=ResourceLocation.tryParse(persistent.getString("KingdomPriorProfession"));
                var restore=prior!=null && BuiltInRegistries.VILLAGER_PROFESSION.containsKey(prior)
                    ?BuiltInRegistries.VILLAGER_PROFESSION.get(prior):VillagerProfession.NONE;
                resident.setVillagerData(resident.getVillagerData().setProfession(restore));
            }
            persistent.remove("KingdomPriorProfession");persistent.remove("KingdomAssignedProfession");
        }
        if(employed) {
            var assigned=BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession);
            if(assigned!=null)persistent.putString("KingdomAssignedProfession",assigned.toString());
        }
        boolean changed = previousEmployment != employed;
        resident.getPersistentData().putBoolean(EMPLOYED, employed);
        if (changed || resident.tickCount % 40 == 0)
            KingdomNetwork.CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> resident),
                    new KingdomMcaEmploymentPacket(resident.getUUID(), employed));
        if (!employed || resident.getVillagerData().getProfession() == profession) return;
        // MCA's overridden setVillagerData already selects profession clothes. Calling
        // setProfession additionally rebuilds the brain and would disturb personal life.
        resident.setVillagerData(resident.getVillagerData().setProfession(profession));
    }
    public static void applyClient(Villager resident, boolean employed) {
        if (resident.level().isClientSide) resident.getPersistentData().putBoolean(EMPLOYED, employed);
    }
    public static boolean employed(Villager resident) {
        return resident.getPersistentData().getBoolean(EMPLOYED);
    }
}
