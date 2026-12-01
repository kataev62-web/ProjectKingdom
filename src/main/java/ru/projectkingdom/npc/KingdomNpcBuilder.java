package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;

/**
 * Ancient-Warfare-inspired builder: find a valid worksite, walk to its material
 * depot and place at most one physical block per tick cycle. Uses precisely the
 * same survival placement engine as the player's crafted builder's hammer.
 */
public final class KingdomNpcBuilder {
    private KingdomNpcBuilder() {}

    public static void tick(MinecraftServer server) {
        var sites = KingdomConstructionData.get(server);
        var workers = KingdomNpcData.get(server);
        var used=new java.util.HashSet<java.util.UUID>();
        // Cancelled/paused orders retain physical cargo across saves until their loaded
        // carrier can put it down. Never respawn an absent worker to recover materials.
        for(var worker:workers.all()) {
            var cargo=sites.cargo(worker.entityId);
            if(cargo==null)continue;
            var order=sites.find(cargo.project());
            if(order!=null&&(order.status()==KingdomConstructionData.Status.BUILDING
                    ||order.status()==KingdomConstructionData.Status.WAITING_MATERIALS))continue;
            for(var level:server.getAllLevels()) {
                if(!level.dimension().location().toString().equals(worker.dimension))continue;
                if(level.getEntity(worker.entityId) instanceof Villager carrier&&carrier.isAlive()) {
                    if(drop(level,carrier,cargo.material()))sites.releaseCargo(worker.entityId);
                }
                break;
            }
        }
        for (var site : sites.all()) {
            if (site.status() != KingdomConstructionData.Status.WAITING_MATERIALS
                    && site.status() != KingdomConstructionData.Status.BUILDING) continue;
            if (KingdomConstructionPlans.resolve(server, site.design()) == null) continue;

            ServerLevel level = null;
            for (ServerLevel candidate : server.getAllLevels()) {
                if (candidate.dimension().location().toString().equals(site.dimension())) {
                    level = candidate;
                    break;
                }
            }
            if (level == null) continue;
            BlockPos marker = sites.marker(site);
            if (!KingdomConstructionMarkers.isMarker(level, marker)) continue;

            Villager builder = null;
            KingdomNpcData.Worker assigned=null;
            for (var worker : workers.all()) {
                var held=sites.cargo(worker.entityId);
                if(used.contains(worker.entityId)||(held!=null&&!held.project().equals(site.id())))continue;
                if (!site.owner().equals(worker.employer)
                        || !site.dimension().equals(worker.dimension)
                        || !"builder".equals(worker.job)
                        || !KingdomResidentSchedule.mayProduce(server,worker)
                        || !KingdomNpcDuty.mayExecute(worker.job, worker.order,
                            worker.autonomousIntent, KingdomNpcWorkday.employed(server, worker)))
                    continue;
                var entity = level.getEntity(worker.entityId);
                if (entity instanceof Villager villager && villager.isAlive()
                        && villager.blockPosition().distSqr(marker) <= 48 * 48) {
                    builder = villager;
                    assigned=worker;
                    break;
                }
            }
            if (builder == null) continue;
            used.add(assigned.entityId);
            if (builder.isNoAi()) builder.setNoAi(false);
            var next=KingdomConstructionWork.next(server,site);
            if(next.result()!=KingdomConstructionWork.Result.PLACED)continue;
            var cargo=sites.cargo(assigned.entityId);
            if(cargo!=null&&cargo.cell()!=sites.progress(site.id())) {
                // A player advanced the shared site while this worker was in transit.
                // Preserve the actual item as a real drop instead of silently consuming it.
                if(drop(level,builder,cargo.material()))sites.releaseCargo(assigned.entityId);
                continue;
            }
            if(cargo==null) {
                BlockPos depotPos=KingdomConstructionWork.depotPosition(level,marker,site.owner());
                if(depotPos==null){sites.waiting(site.id());continue;}
                if(!near(builder,depotPos)){walk(builder,depotPos);continue;}
                var depot=KingdomConstructionWork.depot(level,marker,site.owner());
                var desired=KingdomBlockStateCodec.parse(next.material());
                if(!KingdomBlockStateCodec.buildable(desired))continue;
                for(int slot=0;slot<depot.getContainerSize();slot++) {
                    var material=depot.getItem(slot);
                    if(material.isEmpty()||!material.is(desired.getBlock().asItem())
                            ||!depot.canTakeItem(depot,slot,material))continue;
                    var taken=depot.removeItem(slot,1);
                    if(taken.isEmpty())continue;
                    if(!sites.carry(assigned.entityId,site.id(),sites.progress(site.id()),taken)) {
                        // No stock is lost even if another order acquired custody.
                        net.minecraft.world.level.block.Block.popResource(level,depotPos,taken);
                    }
                    depot.setChanged();break;
                }
                continue;
            }
            // Physically deliver this cell's material before invoking shared placement.
            if(!level.hasChunkAt(next.target()))continue;
            if(!near(builder,next.target())){walk(builder,next.target());continue;}
            builder.getNavigation().stop();
            var carried=new net.minecraft.world.SimpleContainer(cargo.material());
            var result=KingdomConstructionWork.placeNext(server,level,site,carried);
            if(result.advanced()) {
                // Already-present cells return unused carried stock to the world.
                if(carried.getItem(0).isEmpty() || drop(level,builder,carried.getItem(0)))
                    sites.releaseCargo(assigned.entityId);
                assigned.workUnits++;assigned.skillXp++;
                assigned.energy=Math.max(0,assigned.energy-1);workers.setDirty();
            }
            if (result.result() == KingdomConstructionWork.Result.NO_MATERIALS
                    || result.result() == KingdomConstructionWork.Result.NO_DEPOT)
                sites.waiting(site.id());
        }
    }
    private static boolean near(Villager worker,BlockPos pos) {
        return worker.distanceToSqr(pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5)<=16;
    }
    private static void walk(Villager worker,BlockPos pos) {
        worker.getNavigation().moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5,.8);
    }
    private static boolean drop(ServerLevel level,Villager npc,net.minecraft.world.item.ItemStack stack) {
        return level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(level,npc.getX(),npc.getY(),npc.getZ(),stack.copy()));
    }
}
