package ru.projectkingdom.npc;

import java.util.List;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.npc.Villager;
import ru.projectkingdom.enterprise.EnterpriseKind;

/** Server operations for UI/autonomy. Economic ownership and debt stay in the existing APIs. */
public final class KingdomLivingWorldService {
    private KingdomLivingWorldService() {}
    public record Result(boolean accepted, String reason) {}
    public record Workplace(UUID id,String name,String profession) {}

    public static String profession(EnterpriseKind kind) {
        if (kind == null) return null;
        return switch(kind) {
            case FARM -> "farmer"; case MINE -> "miner"; case LUMBER -> "lumberjack";
            case SMITHY -> "smith"; case BAKERY -> "baker"; case POTTERY -> "potter";
            case TEXTILE -> "weaver"; case TANNERY -> "tanner";
            case CONSTRUCTION -> "builder"; case COURIER -> "courier";
            default -> null;
        };
    }
    public static List<Workplace> workplaces(MinecraftServer server,UUID actor) {
        if(server==null || actor==null) return List.of();
        var firms=KingdomEnterpriseData.get(server);
        return firms.all().stream().filter(f->firms.mayManage(actor,f.id()))
            .filter(f->firms.core(f.id())!=null && firms.core(f.id()).active())
            .filter(f->profession(firms.kind(f.id()))!=null)
            .map(f->new Workplace(f.id(),f.name(),profession(firms.kind(f.id())))).toList();
    }
    /** New explicit hourly contracts retain the existing daily-rate SavedData representation. */
    public static Result hireHourly(MinecraftServer server,UUID actor,UUID enterprise,UUID resident,long hourlyRate) {
        if(hourlyRate<1 || hourlyRate>416)return new Result(false,"INVALID_HOURLY_RATE");
        return hire(server,actor,enterprise,resident,hourlyRate*24,true);
    }
    /**
     * An explicit hire of the owner: the profession of the resident may change.
     *
     * <p>The profession of the resident is the real one of the workplace and the
     * career of the resident keeps every step of it.
     */
    public static Result hire(MinecraftServer server,UUID actor,UUID enterprise,UUID resident,long dailyRate) {
        return hire(server,actor,enterprise,resident,dailyRate,true);
    }
    /**
     * Hires a resident.
     *
     * @param explicitOwner whether the owner acts explicitly. A mandate hire of
     *        an appointed manager is autonomous: the profession of the resident
     *        is never rewritten, and a resident with another trade is refused.
     */
    public static Result hire(MinecraftServer server,UUID actor,UUID enterprise,UUID resident,long dailyRate,boolean explicitOwner) {
        if(server==null || !server.isSameThread()) return new Result(false,"SERVER_THREAD_REQUIRED");
        if(actor==null || enterprise==null || resident==null || dailyRate<1 || dailyRate>10000)
            return new Result(false,"INVALID_REQUEST");
        var firms=KingdomEnterpriseData.get(server);
        var firm=firms.find(enterprise);
        if(firm==null || !firms.mayManage(actor,enterprise)) return new Result(false,"NO_AUTHORITY");
        var worker=KingdomNpcData.get(server).all().stream().filter(w->resident.equals(w.entityId)).findFirst().orElse(null);
        if(worker==null || !NpcIdentity.canHire(worker.ageYears) || worker.inventoryRecoveryRequired)
            return new Result(false,"RESIDENT_UNAVAILABLE");
        if(KingdomOwnedWorkCargo.pending(server,resident))return new Result(false,"UNDELIVERED_COMPANY_STOCK");
        String job=profession(firms.kind(enterprise));
        if(job==null || firms.core(enterprise)==null || !firms.core(enterprise).active())
            return new Result(false,"WORKPLACE_INACTIVE");
        boolean loaded=false;
        net.minecraft.server.level.ServerLevel workLevel=null;
        for(var level:server.getAllLevels())
            if(worker.dimension.equals(level.dimension().location().toString())
                    && level.getEntity(resident) instanceof Villager npc && npc.isAlive()) {loaded=true;workLevel=level;}
        if(!loaded) return new Result(false,"RESIDENT_UNLOADED");
        var core=firms.core(enterprise);
        var corePos=net.minecraft.core.BlockPos.of(core.packedPos());
        if(!worker.dimension.equals(core.dimension()) || !workLevel.hasChunkAt(corePos)
                || !(workLevel.getBlockEntity(corePos) instanceof ru.projectkingdom.enterprise.EnterpriseCoreBlockEntity placed)
                || !placed.bound() || !enterprise.equals(placed.enterpriseId()) || !firm.owner().equals(placed.owner()))
            return new Result(false,"PHYSICAL_WORKPLACE_UNAVAILABLE");
        var payroll=KingdomEnterprisePayrollData.get(server);
        var prior=payroll.contract(enterprise,resident);
        if(prior!=null && prior.active())
            return new Result(firm.owner().equals(worker.employer) && enterprise.toString().equals(worker.workplaceId)
                && job.equals(worker.job) && prior.dailyCopper()==dailyRate,"EXISTING_CONTRACT");
        if(worker.employer!=null || payroll.all().stream().anyMatch(c->resident.equals(c.worker()) && c.active()))
            return new Result(false,"ALREADY_EMPLOYED");
        // The profession of a resident is never rewritten by an autonomous hire:
        // a miner stays a miner and is not turned into a builder.
        if(!explicitOwner && KingdomProfessionPolicy.conflicts(worker.job,job))
            return new Result(false,KingdomProfessionPolicy.MISMATCH);
        String oldJob=worker.job;
        worker.job=KingdomProfessionPolicy.resolveJob(worker.job,job,explicitOwner); // Payroll records the real inferred profession in career history.
        try {
            if(!payroll.hire(server,actor,enterprise,resident,dailyRate)) {
                worker.job=oldJob;
                return new Result(false,"PAYROLL_REJECTED");
            }
        } catch(RuntimeException failure) { worker.job=oldJob;throw failure; }
        worker.employer=firm.owner();worker.workplaceId=enterprise.toString();worker.workplaceMod="kingdomnpc";
        worker.hasSource=false;worker.hasDestination=false;worker.hasWorkstation=false;
        var raw=firms.storageBinding(enterprise,ru.projectkingdom.enterprise.EnterpriseBindingRole.RAW_STORAGE);
        var output=firms.storageBinding(enterprise,ru.projectkingdom.enterprise.EnterpriseBindingRole.FINISHED_STORAGE);
        if(raw!=null && worker.dimension.equals(raw.dimension())) {
            worker.hasSource=true;worker.sourceX=raw.pos().getX();worker.sourceY=raw.pos().getY();worker.sourceZ=raw.pos().getZ();
        }
        if(output!=null && worker.dimension.equals(output.dimension())) {
            worker.hasDestination=true;worker.destX=output.pos().getX();worker.destY=output.pos().getY();worker.destZ=output.pos().getZ();
        }
        worker.dailyWage=(int)dailyRate;worker.order="work";worker.contractPaused=false;
        worker.autonomousIntent="CONTINUE_ASSIGNED_JOB";
        KingdomNpcData.get(server).setDirty();
        return new Result(true,"HIRED_DAILY_CONTRACT");
    }
    /** Stable aptitude affects action cadence, never recipe yield or native tool requirements. */
    public static int aptitude(UUID resident,String job) {
        if(resident==null || job==null) return 0;
        return Math.floorMod(Long.hashCode(resident.getMostSignificantBits() ^ resident.getLeastSignificantBits())
            ^ job.hashCode(),101);
    }
    public static int workInterval(int skillLevel,int aptitude) {
        return skillLevel >= 5+(100-Math.max(0,Math.min(100,aptitude)))/25 ? 20 : 40;
    }
    public static String skill(String job) {
        return switch(job==null?"":job) {
            case "miner" -> "mining";case "lumberjack" -> "forestry";case "farmer" -> "farming";
            default -> job==null?"free":job;
        };
    }
    public static int workInterval(MinecraftServer server,KingdomNpcData.Worker worker) {
        var skill=KingdomResidentDevelopment.get(server).skillsOf(worker.entityId).get(skill(worker.job));
        return workInterval(skill==null?0:skill.level(),aptitude(worker.entityId,worker.job));
    }
}
