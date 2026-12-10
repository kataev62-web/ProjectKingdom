package ru.projectkingdom.npc;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Global economy and contracts, persistent independently of loaded chunks. */
public final class KingdomNpcData extends SavedData {
    public static final String DATA_NAME = "kingdom_npc_v1";
    public final Map<Integer, Worker> workers = new LinkedHashMap<>();
    /** The index of the residents by the identity of their entity: one resident, one record. */
    private final Map<UUID, Worker> byEntity = new LinkedHashMap<>();
    public final Map<UUID, Long> accounts = new LinkedHashMap<>();
    public int nextId = 1;

    public static KingdomNpcData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomNpcData::load, KingdomNpcData::new, DATA_NAME);
    }

    public static KingdomNpcData load(CompoundTag root) {
        KingdomNpcData data = new KingdomNpcData();
        data.nextId = Math.max(1, root.getInt("NextId"));
        ListTag list = root.getList("Workers", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            Worker worker = Worker.load(entry);
            data.workers.put(worker.id, worker);
            // The index of the residents is rebuilt from the save: a record
            // without an identity never becomes a resident of the kingdom.
            if (worker.entityId != null && !worker.entityId.equals(new UUID(0L, 0L)))
                data.byEntity.put(worker.entityId, worker);
        }
        ListTag accounts = root.getList("Accounts", Tag.TAG_COMPOUND);
        for (int i = 0; i < accounts.size(); i++) {
            CompoundTag entry = accounts.getCompound(i);
            if (entry.hasUUID("Player")) data.accounts.put(entry.getUUID("Player"), Math.max(0, entry.getLong("Balance")));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        root.putInt("NextId", nextId);
        ListTag list = new ListTag();
        for (Worker worker : workers.values()) list.add(worker.save());
        root.put("Workers", list);
        ListTag balances = new ListTag();
        for (var entry : accounts.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Player", entry.getKey());
            tag.putLong("Balance", entry.getValue());
            balances.add(tag);
        }
        root.put("Accounts", balances);
        return root;
    }

    public Worker add(UUID entityId, String name, String dimension, long gameDay) {
        Worker worker = new Worker(nextId++, entityId, name, dimension, gameDay);
        workers.put(worker.id, worker);
        if (entityId != null) byEntity.put(entityId, worker);
        setDirty();
        return worker;
    }

    /**
     * The record of a resident by the identity of his entity.
     *
     * <p>The identity of the entity is the identity of the resident: a villager
     * of MCA that is loaded again is never a second resident.
     */
    public Worker findByEntity(UUID entityId) {
        if (entityId == null) return null;
        var indexed = byEntity.get(entityId);
        if (indexed != null) return indexed;
        for (var worker : workers.values())
            if (entityId.equals(worker.entityId)) {
                byEntity.put(entityId, worker);
                return worker;
            }
        return null;
    }

    /**
     * Registers the resident once.
     *
     * <p>The record of an already known resident is returned unchanged: the
     * contracts, the home and the profession of a resident are never reset by
     * the mere fact that his chunk was loaded again.
     */
    public Worker ensureWorker(UUID entityId, String name, String dimension, long gameDay) {
        var existing = findByEntity(entityId);
        if (existing != null) return existing;
        return add(entityId, name, dimension, gameDay);
    }

    /** A confirmed entity death removes its ACTIVE worker record. Chunk unloads never call this. */
    public Worker removeByEntity(UUID entityId){
        if(entityId==null)return null;
        for(var entry:workers.entrySet()){
            if(!entityId.equals(entry.getValue().entityId))continue;
            Worker dead=entry.getValue();
            workers.remove(entry.getKey());
            byEntity.remove(entityId);
            setDirty();return dead;
        }
        return null;
    }

    public long balance(UUID playerId) { return accounts.getOrDefault(playerId, 0L); }

    public void deposit(UUID playerId, long count) {
        if (count <= 0 || count > 2304) throw new IllegalArgumentException("Deposit range 1..2304");
        accounts.put(playerId, Math.addExact(balance(playerId), count));
        setDirty();
    }

    public Collection<Worker> all() { return workers.values(); }

    public static final class Worker {
        static final int MAX_SOCIAL_MEMORIES = 512;
        public final int id;
        public final UUID entityId;
        public final String name;
        public final String dimension;
        public UUID employer;
        public String job = "free";
        /** Persistent personal motivation; does not grant a title or dissolve a contract. */
        public KingdomNpcCareerPolicy.Path careerPath;
        public int dailyWage = 2;
        public long earned = 0;
        public long lastPaidDay;
        public int unpaidDays = 0;
        public boolean contractPaused = false;
        // Saved independently of loaded chunks; defaults preserve 0.1.0 worlds.
        public String order = "wander";
        public long workUnits = 0;
        public long lastWorkedDay;
        public int homeX, homeY, homeZ;
        public boolean hasHome = false;
    // The bed of the tavern is a temporary home: the resident keeps looking.
    public boolean homeIsTemporary = false;
        /** Last actual observed position inside the legally owned city, not an invented home. */
        public boolean hasLastSafe=false;
        public int lastSafeX,lastSafeY,lastSafeZ;
        public long produced = 0; // Virtual test-resource ledger, not items or money.
        public int skillXp = 0;
        // Life simulation values 0..100 (persistent, server authoritative).
        public int hunger = 80;
        /** Five TFC-style nutrition groups. Defaults preserve older saves. */
        public int dietGrain=50,dietFruit=50,dietVegetables=50,dietProtein=50,dietDairy=50;
        public long lastMealDay=-1;
        public long lastMealTick=-1;
        /** Employer explicitly supplies meals from this worker's marked finished warehouse. */
        public boolean rationsEnabled=false;
        /** Explicit native-death loot must be delivered before further animal work. */
        public boolean butcherDelivery=false;
        public int energy = 80;
        /** Critical fatigue survives reload until observed rest restores enough energy. */
        public boolean fatigueRestRequired = false;
        public int morale = 70;
        public int safety = 70;
        /** Thirst 0..100: the real drinks of TFC lower it, the work in the heat raises it. */
        public int thirst = 80;
        /** The game day of the last drink, so the water is not drunk twice in a day. */
        public long lastDrinkDay = -1;
        public long lastRiteDay = -1;
        public String settlement = "wilderness";
        public String familyName = "";
        public long lastLifeDay;
        public int lifeSeed = 0;
        public int personalStock = 0; // test provisions, cannot be traded for currency
        /** Per-player social memory only; it grants no ownership, employment or payment rights. */
        public final Map<UUID, NpcSocialMemory> socialMemory = new LinkedHashMap<>();

        // Identity fields survive unloaded chunks and server restarts.
        public String gender = "unspecified";
        public int ageYears = 25;
        public long ageAnchorDay;
        public int ageDaysAccumulated = 0;
        public String originMod = "minecraft"; // Optional external origin; not an integration claim.
        public String workplaceMod = "kingdomnpc";
        public String workplaceId = "";
        public String smithRecipeId = "";
        public boolean smithOutputReady = false;
        // Real physical logistics: one small carried stack; persists on every save.
        public boolean hasSource=false, hasDestination=false;
        public int sourceX,sourceY,sourceZ,destX,destY,destZ;
        public ItemStack cargo=ItemStack.EMPTY;
        // Optional original AstikorCarts entity, identified by UUID; no hard mod dependency.
        public UUID courierCart;
        // Only items in the actual cart inventory are counted here; never a virtual stack.
        public UUID cartCargoOrder;
        public int cartCargoCount;
        // Persistent courier diagnostics and non-destructive navigation recovery.
        public String courierStatus="IDLE";
        public long courierLastProgressTick;
        public int courierLastX, courierLastY, courierLastZ;
        public int courierStallAttempts;
        /**
         * The working view of the belongings of the resident.
         *
         * <p>The view is transient on purpose: the physical container of the
         * villager is the only place where the belongings live and where they
         * are saved. The view is filled from the container before the work and
         * written back into the container afterwards, so that a restart can
         * neither duplicate nor lose an item.
         */
        public transient java.util.List<ItemStack> fieldInventory=new java.util.ArrayList<>();
        /** NPC personal physical coin purse (distinct from goods/courier cargo). */
        public java.util.List<ItemStack> wagePurse=new java.util.ArrayList<>();
        public transient ItemStack fieldTool=ItemStack.EMPTY;
        /** Owned migration/flush overflow; saved separately from the transient mirror. */
        public java.util.List<ItemStack> pendingMigration=new java.util.ArrayList<>();
        /** Whether the resident owns a real container of its own. */
        public boolean physicalBag=false;
        /** A failed flush retains its intended view for retry, including across saves. */
        public boolean pendingInventoryFlush=false;
        public boolean inventoryRecoveryRequired=false;
        public long fieldHarvested=0;
        public long deliveredItems=0;
        public long bakedBread=0;
        // Server-side planning; not fake production. No actual mod recipe without adapter.
        // NPC supply inquiry is an intent, never a paid order until physical cash is transferred.
        public String supplyItem="";
        public int supplyCount=0;
        public long supplyNextAttempt=0;
        public String supplyStatus="IDLE";
        /** Live mine work diagnosis; persisted to survive unloading and restarts. */
        public String mineStatus="Не назначена шахта";
        public long supplyQuoteCopper=0;
        public String supplyOrderId="";
        public int supplyDeskX,supplyDeskY,supplyDeskZ;
        public String autonomousIntent="IDLE";
        /**
         * The goods of the enterprise that the resident really carries.
         *
         * <p>The record belongs to the save file of the resident: the restart of
         * the server never turns the goods of the employer into the belongings
         * of the resident and never loses them either.</p>
         */
        public final java.util.List<KingdomNpcCargo> enterpriseCargo=new java.util.ArrayList<>();
        /**
         * The Kingdom Engine assigned this resident to a workplace.
         *
         * <p>The engine owns the work of the resident while the flag stands: the
         * planner of the mod does not take the job away from the engine.</p>
         */
        public boolean engineAssigned=false;
        public boolean hasWorkstation=false;
        public int workX,workY,workZ;

        Worker(int id, UUID entityId, String name, String dimension, long day) {
            this.id = id; this.entityId = entityId; this.name = name;
            this.dimension = dimension; this.lastPaidDay = day; this.lastWorkedDay = day; this.ageAnchorDay = day; this.lastLifeDay = day;
            this.careerPath = KingdomNpcCareerPolicy.initial(entityId);
        }
        static Worker load(CompoundTag t) {
            Worker w = new Worker(t.getInt("Id"), t.getUUID("Entity"), t.getString("Name"), t.getString("Dimension"), t.getLong("LastPaid"));
            if (t.hasUUID("Employer")) w.employer = t.getUUID("Employer");
            w.careerPath = KingdomNpcCareerPolicy.parse(
                    t.contains("CareerPath",Tag.TAG_STRING)?t.getString("CareerPath"):null,
                    w.entityId);
            w.job = t.getString("Job");
            w.dailyWage = Math.max(1, t.getInt("Wage"));
            w.earned = Math.max(0, t.getLong("Earned"));
            w.unpaidDays = Math.max(0, t.getInt("Unpaid"));
            w.contractPaused = t.getBoolean("Paused");
            w.order = t.contains("Order", Tag.TAG_STRING) ? t.getString("Order") : "wander";
            w.workUnits = Math.max(0L, t.getLong("WorkUnits"));
            w.produced = Math.max(0L, t.getLong("Produced"));
            w.lastWorkedDay = t.contains("LastWorked", Tag.TAG_LONG) ? t.getLong("LastWorked") : w.lastPaidDay;
            w.skillXp = Math.max(0, t.getInt("SkillXp"));
            w.hunger = t.contains("Hunger", Tag.TAG_INT) ? NpcLife.clamp(t.getInt("Hunger")) : 80;
            w.dietGrain=t.contains("DietGrain",Tag.TAG_INT)?NpcLife.clamp(t.getInt("DietGrain")):50;
            w.dietFruit=t.contains("DietFruit",Tag.TAG_INT)?NpcLife.clamp(t.getInt("DietFruit")):50;
            w.dietVegetables=t.contains("DietVegetables",Tag.TAG_INT)?NpcLife.clamp(t.getInt("DietVegetables")):50;
            w.dietProtein=t.contains("DietProtein",Tag.TAG_INT)?NpcLife.clamp(t.getInt("DietProtein")):50;
            w.dietDairy=t.contains("DietDairy",Tag.TAG_INT)?NpcLife.clamp(t.getInt("DietDairy")):50;
            w.lastMealTick=t.contains("LastMealTick",Tag.TAG_LONG)?t.getLong("LastMealTick"):-1;
            w.lastMealDay=t.contains("LastMealDay",Tag.TAG_LONG)?t.getLong("LastMealDay"):-1;
    w.lastRiteDay=t.contains("LastRiteDay",Tag.TAG_LONG)?t.getLong("LastRiteDay"):-1;
            w.rationsEnabled=t.getBoolean("RationsEnabled");
            w.butcherDelivery=t.getBoolean("ButcherDelivery");
            w.energy = t.contains("Energy", Tag.TAG_INT) ? NpcLife.clamp(t.getInt("Energy")) : 80;
            w.fatigueRestRequired = t.getBoolean("FatigueRestRequired");
            w.morale = t.contains("Morale", Tag.TAG_INT) ? NpcLife.clamp(t.getInt("Morale")) : 70;
            w.safety = t.contains("Safety", Tag.TAG_INT) ? NpcLife.clamp(t.getInt("Safety")) : 70;
            w.thirst = t.contains("Thirst", Tag.TAG_INT) ? NpcLife.clamp(t.getInt("Thirst")) : 80;
            w.lastDrinkDay = t.contains("LastDrinkDay", Tag.TAG_LONG) ? t.getLong("LastDrinkDay") : -1;
            w.settlement = t.contains("Settlement", Tag.TAG_STRING) ? t.getString("Settlement") : "wilderness";
            w.familyName = t.contains("FamilyName", Tag.TAG_STRING) ? t.getString("FamilyName") : "";
            w.lastLifeDay = t.contains("LastLifeDay", Tag.TAG_LONG) ? t.getLong("LastLifeDay") : w.lastPaidDay;
            w.personalStock = Math.max(0,t.getInt("PersonalStock"));
            w.gender = t.contains("Gender", Tag.TAG_STRING) ? NpcIdentity.gender(t.getString("Gender")) : "unspecified";
            w.ageYears = t.contains("AgeYears", Tag.TAG_INT) ? NpcIdentity.validAge(t.getInt("AgeYears")) : 25;
            w.ageAnchorDay = t.contains("AgeAnchorDay", Tag.TAG_LONG) ? t.getLong("AgeAnchorDay") : w.lastPaidDay;
            w.ageDaysAccumulated = t.contains("AgeDaysAccumulated", Tag.TAG_INT) ? Math.max(0, t.getInt("AgeDaysAccumulated")) % NpcIdentity.DAYS_PER_YEAR : 0;
            w.originMod = t.contains("OriginMod", Tag.TAG_STRING) ? t.getString("OriginMod") : "minecraft";
            w.workplaceMod = t.contains("WorkplaceMod", Tag.TAG_STRING) ? t.getString("WorkplaceMod") : "kingdomnpc";
            w.workplaceId = t.contains("WorkplaceId", Tag.TAG_STRING) ? t.getString("WorkplaceId") : "";
            w.smithRecipeId=t.getString("SmithRecipeId");w.smithOutputReady=t.getBoolean("SmithOutputReady");
            w.hasSource=t.getBoolean("HasSource"); w.hasDestination=t.getBoolean("HasDestination");
            w.sourceX=t.getInt("SourceX");w.sourceY=t.getInt("SourceY");w.sourceZ=t.getInt("SourceZ");
            w.destX=t.getInt("DestX");w.destY=t.getInt("DestY");w.destZ=t.getInt("DestZ");
            if(t.contains("Cargo",Tag.TAG_COMPOUND)) w.cargo=ItemStack.of(t.getCompound("Cargo"));
            if(t.hasUUID("CourierCart")) w.courierCart=t.getUUID("CourierCart");
            if(t.hasUUID("CartCargoOrder")) w.cartCargoOrder=t.getUUID("CartCargoOrder");
            w.cartCargoCount=Math.max(0,t.getInt("CartCargoCount"));
            w.courierStatus=t.contains("CourierStatus",Tag.TAG_STRING)?t.getString("CourierStatus"):"IDLE";
            w.courierLastProgressTick=Math.max(0,t.getLong("CourierLastProgressTick"));
            w.courierLastX=t.getInt("CourierLastX");w.courierLastY=t.getInt("CourierLastY");w.courierLastZ=t.getInt("CourierLastZ");
            w.courierStallAttempts=Math.max(0,t.getInt("CourierStallAttempts"));
            // The belongings of an old world are moved into the real container
            // of the resident as soon as it is bound. They are never saved a
            // second time.
            w.physicalBag=t.getBoolean("PhysicalBag");
            w.pendingInventoryFlush=t.getBoolean("PendingInventoryFlush");
            w.inventoryRecoveryRequired=t.getBoolean("InventoryRecoveryRequired");
            ListTag pending=t.getList("PendingMigration",Tag.TAG_COMPOUND);
            for(int i=0;i<pending.size();i++) {
                ItemStack stack=ItemStack.of(pending.getCompound(i));
                if(!stack.isEmpty())w.pendingMigration.add(stack);
            }
            if(t.contains("FieldTool",Tag.TAG_COMPOUND))w.fieldTool=ItemStack.of(t.getCompound("FieldTool"));
            w.fieldHarvested=Math.max(0L,t.getLong("FieldHarvested"));
            ListTag fieldItems=t.getList("FieldInventory",Tag.TAG_COMPOUND);
            for(int i=0;i<fieldItems.size();i++){
                ItemStack stack=ItemStack.of(fieldItems.getCompound(i));
                if(!stack.isEmpty())w.fieldInventory.add(stack);}
            ListTag wages=t.getList("WagePurse",Tag.TAG_COMPOUND);
            for(int i=0;i<wages.size()&&i<36;i++){ItemStack coin=ItemStack.of(wages.getCompound(i));
                if(!coin.isEmpty() && KingdomCurrency.value(coin)>0)w.wagePurse.add(coin);}
            ListTag social=t.getList("SocialMemory", Tag.TAG_COMPOUND);
            for(int i=0;i<social.size();i++){
                CompoundTag tag=social.getCompound(i);
                if(!tag.hasUUID("Player"))continue;
                w.remember(tag.getUUID("Player"),new NpcSocialMemory(
                    tag.getInt("Reputation"),tag.getInt("Conversations"),tag.getInt("Helped"),
                    tag.getString("LastTopic"),tag.getLong("LastDay")));
            }

            w.deliveredItems=Math.max(0L,t.getLong("DeliveredItems"));
            w.bakedBread=Math.max(0L,t.getLong("BakedBread"));
            w.supplyQuoteCopper=Math.max(0,t.getLong("SupplyQuoteCopper"));
            w.supplyOrderId=t.getString("SupplyOrderId");
            w.supplyItem=t.getString("SupplyItem");
            w.supplyCount=Math.max(0,Math.min(2304,t.getInt("SupplyCount")));
            w.supplyNextAttempt=Math.max(0,t.getLong("SupplyNextAttempt"));
            w.supplyStatus=t.contains("SupplyStatus",Tag.TAG_STRING)?t.getString("SupplyStatus"):"IDLE";
            w.mineStatus=t.contains("MineStatus",Tag.TAG_STRING)?t.getString("MineStatus"):"Не назначена шахта";
            w.supplyDeskX=t.getInt("SupplyDeskX");w.supplyDeskY=t.getInt("SupplyDeskY");w.supplyDeskZ=t.getInt("SupplyDeskZ");
            w.autonomousIntent=t.contains("AutonomousIntent",Tag.TAG_STRING)?t.getString("AutonomousIntent"):"IDLE";
            w.engineAssigned=t.getBoolean("EngineAssigned");
            ListTag cargoList=t.getList("EnterpriseCargo",Tag.TAG_COMPOUND);
            for(int i=0;i<cargoList.size();i++){
                KingdomNpcCargo held=KingdomNpcCargo.load(cargoList.getCompound(i));
                if(held!=null)w.enterpriseCargo.add(held);
            }
            w.hasWorkstation=t.getBoolean("HasWorkstation");
            w.workX=t.getInt("WorkX");w.workY=t.getInt("WorkY");w.workZ=t.getInt("WorkZ");
            w.hasLastSafe=t.getBoolean("HasLastSafe");
            if(w.hasLastSafe){
                w.lastSafeX=t.getInt("LastSafeX");
                w.lastSafeY=t.getInt("LastSafeY");
                w.lastSafeZ=t.getInt("LastSafeZ");
            }
            w.hasHome = t.getBoolean("HasHome");
    w.homeIsTemporary = t.getBoolean("HomeIsTemporary");
            if (w.hasHome) { w.homeX=t.getInt("HomeX"); w.homeY=t.getInt("HomeY"); w.homeZ=t.getInt("HomeZ"); }
            return w;
        }
        CompoundTag save() {
            CompoundTag t = new CompoundTag();
            t.putInt("Id", id); t.putUUID("Entity", entityId); t.putString("Name", name);
            t.putString("Dimension", dimension); t.putLong("LastPaid", lastPaidDay);
            if (employer != null) t.putUUID("Employer", employer);
            t.putString("Job", job); t.putInt("Wage", dailyWage);
            t.putString("CareerPath",careerPath.name());
            t.putLong("Earned", earned); t.putInt("Unpaid", unpaidDays);
            t.putBoolean("Paused", contractPaused);
            t.putString("Order", order); t.putLong("WorkUnits", workUnits);
            t.putLong("Produced", produced); t.putLong("LastWorked", lastWorkedDay);
            t.putInt("SkillXp", skillXp); t.putBoolean("HasHome", hasHome); t.putBoolean("HomeIsTemporary", homeIsTemporary);
            t.putBoolean("HasLastSafe",hasLastSafe);
            if(hasLastSafe){t.putInt("LastSafeX",lastSafeX);t.putInt("LastSafeY",lastSafeY);t.putInt("LastSafeZ",lastSafeZ);}
            t.putInt("Hunger",hunger);t.putInt("Energy",energy);t.putInt("Morale",morale);t.putInt("Safety",safety);
            t.putInt("Thirst",thirst);t.putLong("LastDrinkDay",lastDrinkDay);
            t.putBoolean("FatigueRestRequired",fatigueRestRequired);
            t.putInt("DietGrain",dietGrain);t.putInt("DietFruit",dietFruit);
            t.putInt("DietVegetables",dietVegetables);t.putInt("DietProtein",dietProtein);
            t.putInt("DietDairy",dietDairy);t.putLong("LastRiteDay",lastRiteDay);t.putLong("LastMealDay",lastMealDay);t.putLong("LastMealTick",lastMealTick);
            t.putBoolean("RationsEnabled",rationsEnabled);
            t.putBoolean("ButcherDelivery",butcherDelivery);
            t.putString("Settlement",settlement);t.putString("FamilyName",familyName);
            t.putLong("LastLifeDay",lastLifeDay);t.putInt("PersonalStock",personalStock);
            t.putString("Gender", gender); t.putInt("AgeYears", ageYears);
            t.putLong("AgeAnchorDay", ageAnchorDay); t.putInt("AgeDaysAccumulated", ageDaysAccumulated);
            t.putString("OriginMod", originMod); t.putString("WorkplaceMod", workplaceMod);
            t.putString("WorkplaceId", workplaceId);
            t.putString("SmithRecipeId",smithRecipeId);t.putBoolean("SmithOutputReady",smithOutputReady);
            t.putBoolean("HasSource",hasSource);t.putBoolean("HasDestination",hasDestination);
            t.putInt("SourceX",sourceX);t.putInt("SourceY",sourceY);t.putInt("SourceZ",sourceZ);
            t.putInt("DestX",destX);t.putInt("DestY",destY);t.putInt("DestZ",destZ);
            if(!cargo.isEmpty())t.put("Cargo",cargo.save(new CompoundTag()));
            if(courierCart!=null)t.putUUID("CourierCart",courierCart);
            if(cartCargoOrder!=null)t.putUUID("CartCargoOrder",cartCargoOrder);
            t.putInt("CartCargoCount",cartCargoCount);
            t.putString("CourierStatus",courierStatus);
            t.putLong("CourierLastProgressTick",courierLastProgressTick);
            t.putInt("CourierLastX",courierLastX);t.putInt("CourierLastY",courierLastY);t.putInt("CourierLastZ",courierLastZ);
            t.putInt("CourierStallAttempts",courierStallAttempts);
            // The working view of the belongings is saved only for a resident
            // without a real container of its own: the container of MCA holds
            // the real items and saves them with the entity.
            t.putLong("FieldHarvested",fieldHarvested);
            ListTag fieldItems=new ListTag();
            t.putBoolean("PhysicalBag",physicalBag);
            t.putBoolean("PendingInventoryFlush",pendingInventoryFlush);
            t.putBoolean("InventoryRecoveryRequired",inventoryRecoveryRequired);
            ListTag pending=new ListTag();
            for(ItemStack stack:pendingMigration)
                if(!stack.isEmpty())pending.add(stack.save(new CompoundTag()));
            t.put("PendingMigration",pending);
            if(!physicalBag || pendingInventoryFlush){
                if(!fieldTool.isEmpty())t.put("FieldTool",fieldTool.save(new CompoundTag()));
                for(ItemStack stack:fieldInventory)
                    if(!stack.isEmpty())fieldItems.add(stack.save(new CompoundTag()));
            }
            t.put("FieldInventory",fieldItems);
            ListTag wages=new ListTag();for(ItemStack coin:wagePurse)
                if(!coin.isEmpty() && KingdomCurrency.value(coin)>0)wages.add(coin.save(new CompoundTag()));
            t.put("WagePurse",wages);
            ListTag social=new ListTag();
            for(var entry:socialMemory.entrySet()){
                CompoundTag tag=new CompoundTag();
                tag.putUUID("Player",entry.getKey());
                tag.putInt("Reputation",entry.getValue().reputation());
                tag.putInt("Conversations",entry.getValue().conversations());
                tag.putInt("Helped",entry.getValue().helped());
                tag.putString("LastTopic",entry.getValue().lastTopic());
                tag.putLong("LastDay",entry.getValue().lastDay());
                social.add(tag);
            }
            t.put("SocialMemory", social);
            t.putLong("DeliveredItems",deliveredItems);
            t.putLong("BakedBread",bakedBread);
            t.putLong("SupplyQuoteCopper",supplyQuoteCopper);t.putString("SupplyOrderId",supplyOrderId);
            t.putString("SupplyItem",supplyItem);t.putInt("SupplyCount",supplyCount);
            t.putLong("SupplyNextAttempt",supplyNextAttempt);t.putString("SupplyStatus",supplyStatus);
            t.putString("MineStatus",mineStatus);
            t.putInt("SupplyDeskX",supplyDeskX);t.putInt("SupplyDeskY",supplyDeskY);t.putInt("SupplyDeskZ",supplyDeskZ);
            t.putString("AutonomousIntent", autonomousIntent);
            t.putBoolean("EngineAssigned", engineAssigned);
            ListTag cargoList=new ListTag();
            for(KingdomNpcCargo held:enterpriseCargo)cargoList.add(held.save());
            t.put("EnterpriseCargo", cargoList);
            t.putBoolean("HasWorkstation",hasWorkstation);
            t.putInt("WorkX",workX);t.putInt("WorkY",workY);t.putInt("WorkZ",workZ);
            if (hasHome) {t.putInt("HomeX", homeX);t.putInt("HomeY", homeY);t.putInt("HomeZ", homeZ);}
            return t;
        }

        public NpcSocialMemory social(UUID player) {
            return player == null ? NpcSocialMemory.neutral()
                    : socialMemory.getOrDefault(player,NpcSocialMemory.neutral());
        }

        public void remember(UUID player, NpcSocialMemory memory) {
            if(player==null || memory==null)return;
            // LinkedHashMap iteration is oldest to newest. Refreshing an existing
            // player moves it to the newest end; old saves over capacity retain
            // the most recent 512 entries instead of silently keeping the oldest.
            socialMemory.remove(player);
            socialMemory.put(player,memory);
            while(socialMemory.size()>MAX_SOCIAL_MEMORIES) {
                var oldest=socialMemory.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
        }
    }
}
