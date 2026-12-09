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
        if (!KingdomMcaAdapter.isResident(resident) || resident.level().isClientSide) return;
        // The temporary self-defence of a resident is not a trade: the profession
        // of the resident survives it and is shown unchanged.
        String job = KingdomProfessionPolicy.afterTemporaryDefense(worker.job);
        boolean employed = worker.employer != null && !"free".equals(job);
        // The profession of a resident of the kingdom belongs to the Kingdom:
        // MCA never keeps another profession, the guard of the village for
        // example, and never changes it on its own.
        boolean assigned = !"free".equals(job);
        synchronize(resident, employed, profession(job), assigned);
    }
    /** Resolve a real title only: a miner must never be displayed as a mason. */
    public static VillagerProfession profession(String job) {
        String id = professionId(job);
        if (id.startsWith("kingdomnpc:")) return KingdomMcaProfessions.forJob(job);
        ResourceLocation key = new ResourceLocation(id);
        return BuiltInRegistries.VILLAGER_PROFESSION.containsKey(key)
                ? BuiltInRegistries.VILLAGER_PROFESSION.get(key) : VillagerProfession.NONE;
    }
    /**
     * The identity of a profession of the Kingdom.
     *
     * <p>Every profession of the registry has its own identity, so MCA never
     * shows a lumberjack as a farmer and a miner as a mason.
     */
    public static String professionId(String job) {
        return switch (job == null ? "free" : job) {
            case "farmer" -> "minecraft:farmer";
            case "smith" -> "minecraft:toolsmith";
            case "guard" -> "mca:guard";
            default -> {
                if (ru.projectkingdom.npc.KingdomProfessionRegistry.known(job)) yield "kingdomnpc:" + job;
                yield "minecraft:none";
            }
        };
    }
    /** Call on contract changes and loaded worker ticks, including unemployed workers. */
    public static void synchronize(Villager resident, boolean employed, VillagerProfession profession) {
        synchronize(resident, employed, profession, employed);
    }
    /**
     * Call on contract changes and loaded worker ticks, including unemployed workers.
     *
     * @param assigned whether the resident has a profession of the Kingdom: the
     *                 profession of such a resident is restored on every tick.
     */
    public static void synchronize(Villager resident, boolean employed, VillagerProfession profession,
                                   boolean assigned) {
        if (!KingdomMcaAdapter.isResident(resident) || resident.level().isClientSide) return;
        boolean previousEmployment=employed(resident);
        var persistent=resident.getPersistentData();
        if(employed && !previousEmployment) {
            var prior=BuiltInRegistries.VILLAGER_PROFESSION.getKey(resident.getVillagerData().getProfession());
            if(prior!=null)persistent.putString("KingdomPriorProfession",prior.toString());
        }
        if(!employed && previousEmployment) {
            var current=BuiltInRegistries.VILLAGER_PROFESSION.getKey(resident.getVillagerData().getProfession());
            String assignedProfession=persistent.getString("KingdomAssignedProfession");
            if(current!=null && (current.toString().equals(assignedProfession)||"kingdomnpc".equals(current.getNamespace()))) {
                var prior=ResourceLocation.tryParse(persistent.getString("KingdomPriorProfession"));
                var restore=prior!=null && BuiltInRegistries.VILLAGER_PROFESSION.containsKey(prior)
                    ?BuiltInRegistries.VILLAGER_PROFESSION.get(prior):VillagerProfession.NONE;
                resident.setVillagerData(resident.getVillagerData().setProfession(restore));
            }
            persistent.remove("KingdomPriorProfession");persistent.remove("KingdomAssignedProfession");
        }
        if(assigned) {
            var assignedProfession=BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession);
            if(assignedProfession!=null)persistent.putString("KingdomAssignedProfession",assignedProfession.toString());
            // The flag of the profession of the Kingdom: MCA never recruits a
            // resident with a profession of the Kingdom as a guard.
            persistent.putBoolean("KingdomProfession",true);
        } else persistent.putBoolean("KingdomProfession",false);
        boolean changed = previousEmployment != employed;
        resident.getPersistentData().putBoolean(EMPLOYED, employed);
        if (changed || resident.tickCount % 40 == 0)
            KingdomNetwork.CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> resident),
                    new KingdomMcaEmploymentPacket(resident.getUUID(), employed));
        if (!assigned || resident.getVillagerData().getProfession() == profession) return;
        // MCA's overridden setVillagerData already selects profession clothes. Calling
        // setProfession additionally rebuilds the brain and would disturb personal life.
        resident.setVillagerData(resident.getVillagerData().setProfession(profession));
    }
    /**
     * Whether the profession of the resident belongs to the Kingdom.
     *
     * <p>A resident of the kingdom keeps the profession of his contract: the
     * guard of the village of MCA never takes a lumberjack or a miner.
     */
    public static boolean keepsProfession(Villager resident) {
        if (!KingdomMcaAdapter.isResident(resident)) return false;
        return resident.getPersistentData().getBoolean("KingdomProfession");
    }
    public static void applyClient(Villager resident, boolean employed) {
        if (resident.level().isClientSide) resident.getPersistentData().putBoolean(EMPLOYED, employed);
    }
    public static boolean employed(Villager resident) {
        return resident.getPersistentData().getBoolean(EMPLOYED);
    }
}
