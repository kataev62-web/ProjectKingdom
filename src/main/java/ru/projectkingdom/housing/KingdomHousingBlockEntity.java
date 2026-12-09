package ru.projectkingdom.housing;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import ru.projectkingdom.housing.KingdomHousingData.Home;
import ru.projectkingdom.housing.KingdomHousingData.Resident;
import ru.projectkingdom.npc.KingdomCivicsData;

/**
 * The household record of one house block.
 *
 * <p>The block entity keeps the same values as the durable record of
 * {@link KingdomHousingData}: the identity of the house, the owner, the
 * settlement, the number of places, the residents with their places, the rent
 * terms, the beds, the household chest and the end of the paid term.
 */
public final class KingdomHousingBlockEntity extends BlockEntity {
    private UUID homeId;
    private UUID owner;
    private String townId = "";
    private int capacity = 1;
    private long priceCopper = KingdomHousingService.DEFAULT_PRICE_COPPER;
    private int days = 7;
    private long expiresAt;
    private final List<BlockPos> beds = new ArrayList<>();
    private BlockPos chest;
    private final List<Resident> residents = new ArrayList<>();

    public KingdomHousingBlockEntity(BlockPos pos, BlockState state) {
        super(KingdomHousingRegistry.ENTITY.get(), pos, state);
    }

    public UUID homeId() { return homeId; }
    public UUID owner() { return owner; }
    public String townId() { return townId; }
    public int capacity() { return capacity; }
    public long priceCopper() { return priceCopper; }
    public int days() { return days; }
    public long expiresAt() { return expiresAt; }
    public BlockPos chest() { return chest; }
    public List<BlockPos> beds() { return List.copyOf(beds); }
    public List<Resident> residents() { return List.copyOf(residents); }

    /** The first house of a player, the owner may open only his own houses. */
    public boolean ownedBy(UUID actor) {
        return owner != null && owner.equals(actor);
    }

    /** The house becomes the property of the placer and joins the settlement. */
    public void placedBy(ServerLevel level, UUID player) {
        if (homeId == null) homeId = UUID.randomUUID();
        if (owner == null) owner = player;
        var civic = KingdomCivicsData.get(level.getServer());
        var town = civic.townAt(level, getBlockPos());
        townId = town == null ? "" : town.id().toString();
        var home = toHome();
        KingdomHousingData.get(level.getServer()).put(home);
        setChanged();
        // The real beds and the real common chest around the house are found.
        KingdomHousingService.refresh(level.getServer(), level, home);
    }

    /** The block is gone: the record of the house dies with the block. */
    public void removed(ServerLevel level) {
        if (homeId != null) KingdomHousingData.get(level.getServer()).remove(homeId);
    }

    /** Copy a durable record into the live block. */
    public void apply(Home home) {
        if (home == null) return;
        homeId = home.id();
        owner = home.owner();
        townId = home.townId();
        capacity = home.capacity();
        priceCopper = home.priceCopper();
        days = home.days();
        expiresAt = home.expiresAt();
        beds.clear();
        beds.addAll(home.beds());
        chest = home.chest();
        residents.clear();
        residents.addAll(home.residents());
        setChanged();
    }

    /** The live values of the block as a durable record. */
    public Home toHome() {
        String dimension = level == null ? "" : level.dimension().location().toString();
        return new Home(homeId == null ? UUID.randomUUID() : homeId, dimension, getBlockPos(),
                owner, townId, capacity, residents, priceCopper, days, beds, chest, expiresAt);
    }

    @Override protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (homeId != null) tag.putUUID("Home", homeId);
        if (owner != null) tag.putUUID("Owner", owner);
        tag.putString("Town", townId);
        tag.putInt("Capacity", capacity);
        tag.putLong("Price", priceCopper);
        tag.putInt("Days", days);
        tag.putLong("Expires", expiresAt);
        if (chest != null) tag.putLong("Chest", chest.asLong());
        var bedTags = new ListTag();
        for (var bed : beds) {
            var bedTag = new CompoundTag();
            if (bed != null) bedTag.putLong("Pos", bed.asLong());
            bedTags.add(bedTag);
        }
        tag.put("Beds", bedTags);
        var residentTags = new ListTag();
        for (var resident : residents) {
            var residentTag = new CompoundTag();
            residentTag.putUUID("Id", resident.id());
            residentTag.putInt("Slot", resident.slot());
            residentTag.putLong("PaidUntil", resident.paidUntil());
            residentTags.add(residentTag);
        }
        tag.put("Residents", residentTags);
    }

    @Override public void load(CompoundTag tag) {
        super.load(tag);
        homeId = tag.hasUUID("Home") ? tag.getUUID("Home") : null;
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        townId = tag.getString("Town");
        capacity = Math.max(1, tag.getInt("Capacity"));
        priceCopper = tag.getLong("Price");
        days = tag.getInt("Days");
        expiresAt = tag.getLong("Expires");
        chest = tag.contains("Chest", Tag.TAG_LONG) ? BlockPos.of(tag.getLong("Chest")) : null;
        beds.clear();
        var bedTags = tag.getList("Beds", Tag.TAG_COMPOUND);
        for (int i = 0; i < bedTags.size(); i++) {
            var bed = bedTags.getCompound(i);
            beds.add(bed.contains("Pos", Tag.TAG_LONG) ? BlockPos.of(bed.getLong("Pos")) : null);
        }
        residents.clear();
        for (var raw : tag.getList("Residents", Tag.TAG_COMPOUND)) {
            var resident = (CompoundTag) raw;
            if (!resident.hasUUID("Id")) continue;
            residents.add(new Resident(resident.getUUID("Id"), resident.getInt("Slot"),
                    resident.getLong("PaidUntil")));
        }
    }
}
