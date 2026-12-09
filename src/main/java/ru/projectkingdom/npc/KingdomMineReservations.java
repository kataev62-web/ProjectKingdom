package ru.projectkingdom.npc;

import java.util.*;
import net.minecraft.core.BlockPos;

/** Ephemeral bounded server-thread leases. Restart releases intent; world blocks remain authoritative. */
public final class KingdomMineReservations {
    private record Cell(String dimension,UUID mine,long position) {}
    private record Lease(UUID worker,long expires) {}
    private final Map<Cell,Lease> leases=new HashMap<>();
    public boolean acquire(String dimension,UUID mine,BlockPos at,UUID worker,long tick){
        if(dimension==null||mine==null||at==null||worker==null)return false;
        leases.entrySet().removeIf(e->e.getValue().expires()<=tick||e.getValue().expires()>tick+200);
        Cell cell=new Cell(dimension,mine,at.asLong());Lease old=leases.get(cell);
        if(old!=null&&!old.worker().equals(worker))return false;
        // One target per worker; navigating miners retain their target, other workers take other cells.
        leases.entrySet().removeIf(e->e.getValue().worker().equals(worker)&&!e.getKey().equals(cell));
        if(old==null&&leases.size()>=4096)return false;
        leases.put(cell,new Lease(worker,tick+200));return true;
    }
    public void release(UUID worker){leases.entrySet().removeIf(e->e.getValue().worker().equals(worker));}
}
