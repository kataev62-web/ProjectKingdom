package ru.projectkingdom.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-side territory and designated storage registry. Default deny for NPC inventory access. */
public final class KingdomTerritories extends SavedData {
    private static final String DATA = "kingdom_npc_territories_v1";
    private final Map<String, UUID> claims = new LinkedHashMap<>();
    private final Map<String, Node> nodes = new LinkedHashMap<>();
    /** One physical storage can carry several roles: raw goods and finished goods at once. */
    public record Node(UUID owner, Set<String> roles) {
        public boolean has(String role) { return role != null && roles.contains(role); }
    }
    private static String chunkKey(ServerLevel level, BlockPos pos) {
        return level.dimension().location() + ":" + (pos.getX() >> 4) + ":" + (pos.getZ() >> 4);
    }
    private static String nodeKey(ServerLevel level, BlockPos pos) {
        return level.dimension().location() + ":" + pos.asLong();
    }
    public static KingdomTerritories get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomTerritories::load, KingdomTerritories::new, DATA);
    }
    public boolean claim(ServerLevel level, BlockPos pos, UUID owner) {
        String key=chunkKey(level,pos);
        if (claims.containsKey(key)) return claims.get(key).equals(owner);
        claims.put(key,owner); setDirty(); return true;
    }
    public UUID owner(ServerLevel level, BlockPos pos) { return claims.get(chunkKey(level,pos)); }
    /** Does not require the target chunk to be loaded. No overwrite of existing claims. */
    public UUID legacyClaimOwner(String dimension,int cx,int cz){
        return claims.get(dimension+":"+cx+":"+cz);
    }
    public boolean claimByChunk(String dimension,int cx,int cz,UUID owner){
        if(dimension==null||owner==null)return false;
        String key=dimension+":"+cx+":"+cz;
        UUID existing=claims.get(key);
        if(existing!=null)return existing.equals(owner);
        claims.put(key,owner);setDirty();return true;
    }

    /**
     * Retirement of a Kingdom city can only release a legacy claim if the
     * expected recorded owner still matches. Never unclaim a different holder.
     */
    public boolean adminReleaseClaim(String dimension,int chunkX,int chunkZ,UUID expectedOwner){
        if(dimension==null||expectedOwner==null)return false;
        String k=dimension+":"+chunkX+":"+chunkZ;
        if(!expectedOwner.equals(claims.get(k)))return false;
        claims.remove(k);
        nodes.entrySet().removeIf(entry -> {
            String prefix=dimension+":";
            if(!entry.getKey().startsWith(prefix))return false;
            try {
                long packed=Long.parseLong(entry.getKey().substring(prefix.length()));
                BlockPos pos=BlockPos.of(packed);
                return pos.getX()>>4==chunkX && pos.getZ()>>4==chunkZ
                    && expectedOwner.equals(entry.getValue().owner());
            }catch(NumberFormatException ex){return false;}
        });
        setDirty();return true;
    }

    /**
     * The city deed is authoritative when a modern town plot exists. The
     * obsolete legacy chunk mirror must not revoke a legally purchased title
     * or give an ex-owner access to a tenant's business inventories.
     */
    public boolean canUse(ServerLevel level, BlockPos pos, UUID owner) {
        if(owner==null||level==null||pos==null)return false;
        var civic=KingdomCivicsData.get(level.getServer());
        var plot=civic.plot(level,pos);
        if(plot!=null){
            String dim=level.dimension().location().toString();
            int cx=pos.getX()>>4,cz=pos.getZ()>>4;
            return owner.equals(civic.plotOwner(dim,cx,cz))
                && civic.leaseContract(dim,cx,cz)==null;
        }
        return owner.equals(owner(level,pos));
    }
    public boolean register(ServerLevel level, BlockPos pos, UUID owner, String role) {
        if (!canUse(level,pos,owner) || !validRole(role)) return false;
        Node existing=nodes.get(nodeKey(level,pos));
        if(existing!=null && !existing.owner().equals(owner))return false;
        nodes.put(nodeKey(level,pos),withRole(existing,owner,role));setDirty();return true;
    }
    /**
     * The roles of one physical storage. One chest of one enterprise may be
     * the raw and the finished storage at once; the storage of somebody else
     * is never taken.
     */
    static Node withRole(Node existing,UUID owner,String role) {
        Set<String> roles=new LinkedHashSet<>();
        if(existing!=null&&existing.owner().equals(owner))roles.addAll(existing.roles());
        roles.add(role);
        return new Node(owner,roles);
    }
    /** The pure rule of the access: the owner of the storage and the role. */
    static boolean accessGranted(Node node,UUID owner,String role) {
        return node!=null&&owner!=null&&node.owner().equals(owner)&&node.has(role);
    }
    /**
     * The access of a hired worker must never depend on a one-off manual bind.
     * A storage that stands on the land of the employer and belongs to no other
     * enterprise is registered for that employer on the first use. A storage of
     * somebody else is never taken: the caller reports the denied access.
     */
    public boolean ensure(ServerLevel level, BlockPos pos, UUID owner, String role) {
        if(owner==null||!validRole(role))return false;
        Node existing=nodes.get(nodeKey(level,pos));
        if(existing!=null){
            if(!existing.owner().equals(owner))return false;
            if(existing.has(role))return canUse(level,pos,owner);
            return register(level,pos,owner,role);
        }
        return register(level,pos,owner,role);
    }
    public boolean usable(ServerLevel level, BlockPos pos, UUID owner, String role) {
        Node node=nodes.get(nodeKey(level,pos));
        return canUse(level,pos,owner) && accessGranted(node,owner,role);
    }
    public String role(ServerLevel level,BlockPos pos) {
        Node node=nodes.get(nodeKey(level,pos));
        if(node==null||node.roles().isEmpty())return "не назначено";
        return node.roles().iterator().next();
    }
    /** Every role of one physical storage: the same chest can be raw and finished. */
    public Set<String> roles(ServerLevel level,BlockPos pos) {
        Node node=nodes.get(nodeKey(level,pos));
        return node==null?Set.of():Set.copyOf(node.roles());
    }
    private static boolean validRole(String role) {
        return "raw".equals(role)||"finished".equals(role)||"workstation".equals(role);
    }
    /** The enterprise that owns the roles of one physical storage. */
    public UUID storageOwner(ServerLevel level, BlockPos pos) {
        Node node=nodes.get(nodeKey(level,pos));
        return node==null?null:node.owner();
    }
    public UUID protectedStorageOwner(ServerLevel level, BlockPos pos) {
        Node node=nodes.get(nodeKey(level,pos));
        return node != null && (node.has("raw") || node.has("finished"))
                ? node.owner() : null;
    }
    static KingdomTerritories load(CompoundTag tag) {
        KingdomTerritories data=new KingdomTerritories();
        ListTag cs=tag.getList("Claims",Tag.TAG_COMPOUND);
        for(int i=0;i<cs.size();i++){CompoundTag row=cs.getCompound(i);if(row.hasUUID("Owner"))data.claims.put(row.getString("Key"),row.getUUID("Owner"));}
        ListTag ns=tag.getList("Nodes",Tag.TAG_COMPOUND);
        for(int i=0;i<ns.size();i++){
            CompoundTag row=ns.getCompound(i);
            if(!row.hasUUID("Owner"))continue;
            Set<String> roles=new LinkedHashSet<>();
            ListTag stored=row.getList("Roles",Tag.TAG_STRING);
            for(int r=0;r<stored.size();r++){String role=stored.getString(r);if(!role.isBlank())roles.add(role);}
            if(roles.isEmpty()&&!row.getString("Role").isBlank())roles.add(row.getString("Role"));
            if(roles.isEmpty())roles.add("raw");
            data.nodes.put(row.getString("Key"),new Node(row.getUUID("Owner"),roles));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag out) {
        ListTag cs=new ListTag();for(var c:claims.entrySet()){CompoundTag t=new CompoundTag();t.putString("Key",c.getKey());t.putUUID("Owner",c.getValue());cs.add(t);}out.put("Claims",cs);
        ListTag ns=new ListTag();for(var n:nodes.entrySet()){CompoundTag t=new CompoundTag();t.putString("Key",n.getKey());t.putUUID("Owner",n.getValue().owner());Set<String> roles=n.getValue().roles();t.putString("Role",roles.isEmpty()?"raw":roles.iterator().next());ListTag rs=new ListTag();for(String role:roles)rs.add(net.minecraft.nbt.StringTag.valueOf(role));t.put("Roles",rs);ns.add(t);}out.put("Nodes",ns);return out;
    }
}
