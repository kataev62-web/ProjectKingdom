package ru.projectkingdom.npc;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import ru.projectkingdom.enterprise.EnterpriseBuildingRegistration;
import ru.projectkingdom.enterprise.EnterpriseTier;

/**
 * Development levels of enterprises.
 *
 * <p>A level raises production capacity, workplaces, work zone size, warehouse capacity,
 * equipment and trade options. The numbers are administration data, not code constants: the
 * concrete limits of a profession and the depth of a mine belong to the later profession
 * stage, so nothing here fixes an unconfirmed limit.
 *
 * <p>An upgrade is never granted by a button. It requires a real, registered building that
 * is physically bigger and really equipped. Everything an enterprise owns - its identifier,
 * cashbox, bank accounts, workers, manager, contracts, warehouse stock, production orders
 * and activity history - is untouched by an upgrade, because only the level is written here.
 */
public final class KingdomEnterpriseTierData extends SavedData {
    private static final String KEY = "kingdom_enterprise_tiers_v1";

    /**
     * The limits of one level. All values are provisional defaults the administration may
     * change; a profession may narrow them further.
     */
    public record Limits(int workplaces, int workZoneRadius, int warehouseSlots,
                         int equipmentSlots, int tradeBlockSlots) {
        public Limits {
            if (workplaces < 0 || workZoneRadius < 0 || warehouseSlots < 0
                    || equipmentSlots < 0 || tradeBlockSlots < 0) {
                throw new IllegalArgumentException("Enterprise limits cannot be negative");
            }
        }
    }

    /**
     * What a real building must show before the next level is granted.
     *
     * @param interiorArea  real registered interior blocks of the enterprise building
     * @param equipment     real equipment blocks inside that building
     * @param containers    real storage containers inside that building
     */
    public record Requirements(int interiorArea, int equipment, int containers) {
        public Requirements {
            if (interiorArea < 0 || equipment < 0 || containers < 0) {
                throw new IllegalArgumentException("Upgrade requirements cannot be negative");
            }
        }
    }

    private final Map<UUID, EnterpriseTier> tiers = new LinkedHashMap<>();
    private final Map<EnterpriseTier, Limits> limits = new EnumMap<>(EnterpriseTier.class);
    private final Map<EnterpriseTier, Requirements> requirements = new EnumMap<>(EnterpriseTier.class);

    public KingdomEnterpriseTierData() {
        // Provisional defaults. The administration may replace every one of them.
        limits.put(EnterpriseTier.SMALL, new Limits(4, 16, 27, 4, 1));
        limits.put(EnterpriseTier.MEDIUM, new Limits(8, 24, 54, 8, 2));
        limits.put(EnterpriseTier.LARGE, new Limits(16, 32, 108, 16, 4));
        // A higher level needs a physically bigger and better equipped building.
        requirements.put(EnterpriseTier.SMALL, new Requirements(0, 0, 0));
        requirements.put(EnterpriseTier.MEDIUM, new Requirements(120, 4, 2));
        requirements.put(EnterpriseTier.LARGE, new Requirements(320, 10, 4));
    }

    public static KingdomEnterpriseTierData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomEnterpriseTierData::load, KingdomEnterpriseTierData::new, KEY);
    }

    public EnterpriseTier tierOf(UUID enterprise) {
        if (enterprise == null) return EnterpriseTier.SMALL;
        return tiers.getOrDefault(enterprise, EnterpriseTier.SMALL);
    }

    public Limits limitsOf(UUID enterprise) {
        return limitsOf(tierOf(enterprise));
    }

    /** The limits of one level, whatever enterprise is asked about. */
    public Limits limitsOf(EnterpriseTier tier) {
        return limits.getOrDefault(tier == null ? EnterpriseTier.SMALL : tier, limits.get(EnterpriseTier.SMALL));
    }

    public Requirements requirementsFor(EnterpriseTier tier) {
        return requirements.getOrDefault(tier, new Requirements(0, 0, 0));
    }

    /** The administration changes the limits of a level. */
    public boolean setLimits(EnterpriseTier tier, Limits value) {
        if (tier == null || value == null) return false;
        limits.put(tier, value);
        setDirty();
        return true;
    }

    /** The administration changes what a level requires. */
    public boolean setRequirements(EnterpriseTier tier, Requirements value) {
        if (tier == null || value == null) return false;
        requirements.put(tier, value);
        setDirty();
        return true;
    }

    public enum UpgradeStatus {
        GRANTED, ALREADY_AT_THIS_LEVEL, NO_NEXT_LEVEL, NO_BUILDING, BUILDING_TOO_SMALL,
        NOT_ENOUGH_EQUIPMENT, NOT_ENOUGH_CONTAINERS, NOT_AUTHORIZED, UNKNOWN_ENTERPRISE
    }

    /**
     * Grants the next level when the real building proves it.
     *
     * <p>The check uses the registered building of the enterprise and counts the real
     * equipment and containers inside it. Nothing is granted when the building is missing
     * or too small, and no chunk is loaded to prove it.
     */
    public UpgradeStatus upgrade(MinecraftServer server, UUID enterprise, UUID actor) {
        if (server == null || enterprise == null) return UpgradeStatus.UNKNOWN_ENTERPRISE;
        var firm = KingdomEnterpriseData.get(server).find(enterprise);
        if (firm == null) return UpgradeStatus.UNKNOWN_ENTERPRISE;
        if (actor == null) return UpgradeStatus.NOT_AUTHORIZED;
        // The owner and the appointed manager may develop the enterprise.
        if (!KingdomEnterpriseManagerData.get(server).mayAct(server, actor, enterprise)) {
            return UpgradeStatus.NOT_AUTHORIZED;
        }
        EnterpriseTier current = tierOf(enterprise);
        EnterpriseTier next = current.next();
        if (next == null) return UpgradeStatus.NO_NEXT_LEVEL;

        var room = EnterpriseBuildingRegistration.get(server).room(enterprise);
        if (room == null) return UpgradeStatus.NO_BUILDING;
        Requirements need = requirementsFor(next);
        if (room.interiorArea() < need.interiorArea()) return UpgradeStatus.BUILDING_TOO_SMALL;

        ServerLevel level = server.overworld();
        EnterpriseBuildingRegistration.Contents contents =
                EnterpriseBuildingRegistration.contents(level, room);
        if (contents.tfcBlocks() + contents.inventories() < need.equipment()) {
            return UpgradeStatus.NOT_ENOUGH_EQUIPMENT;
        }
        if (contents.inventories() < need.containers()) return UpgradeStatus.NOT_ENOUGH_CONTAINERS;

        tiers.put(enterprise, next);
        setDirty();
        // The new level is really granted, so the journal of Avalon records it.
        ru.projectkingdom.quest.AvalonQuestHooks.recordVerified(server, actor,
                ru.projectkingdom.quest.AvalonQuestHooks.Fact.ENTERPRISE_UPGRADED);
        return UpgradeStatus.GRANTED;
    }

    public static String message(UpgradeStatus status) {
        return switch (status) {
            case GRANTED -> "РџСЂРµРґРїСЂРёСЏС‚РёРµ РїРѕР»СѓС‡РёР»Рѕ СЃР»РµРґСѓСЋС‰РёР№ СѓСЂРѕРІРµРЅСЊ. РРјСѓС‰РµСЃС‚РІРѕ, СЂР°Р±РѕС‚РЅРёРєРё Рё РєР°СЃСЃР° СЃРѕС…СЂР°РЅРµРЅС‹.";
            case ALREADY_AT_THIS_LEVEL -> "РџСЂРµРґРїСЂРёСЏС‚РёРµ СѓР¶Рµ РЅР° СЌС‚РѕРј СѓСЂРѕРІРЅРµ.";
            case NO_NEXT_LEVEL -> "РџСЂРµРґРїСЂРёСЏС‚РёРµ РґРѕСЃС‚РёРіР»Рѕ РІС‹СЃС€РµРіРѕ СѓСЂРѕРІРЅСЏ.";
            case NO_BUILDING -> "РџСЂРµРґРїСЂРёСЏС‚РёРµ РґРѕР»Р¶РЅРѕ РёРјРµС‚СЊ Р·Р°СЂРµРіРёСЃС‚СЂРёСЂРѕРІР°РЅРЅРѕРµ Р·РґР°РЅРёРµ.";
            case BUILDING_TOO_SMALL -> "Р—РґР°РЅРёРµ РїСЂРµРґРїСЂРёСЏС‚РёСЏ СЃР»РёС€РєРѕРј РјР°Р»Рѕ РґР»СЏ СЃР»РµРґСѓСЋС‰РµРіРѕ СѓСЂРѕРІРЅСЏ. Р Р°СЃС€РёСЂСЊС‚Рµ РЅР°СЃС‚РѕСЏС‰РµРµ РїРѕРјРµС‰РµРЅРёРµ.";
            case NOT_ENOUGH_EQUIPMENT -> "Р’ Р·РµРЅРёРё РїСЂРµРґРїСЂРёСЏС‚РёСЏ РЅРµРґРѕСЃС‚Р°С‚РѕС‡РЅРѕ РЅР°СЃС‚РѕСЏС‰РµРіРѕ РѕР±РѕСЂСѓРґРѕРІР°РЅРёСЏ.";
            case NOT_ENOUGH_CONTAINERS -> "Р’ Р·РґР°РЅРёРё РїСЂРµРґРїСЂРёСЏС‚РёСЏ РЅРµРґРѕСЃС‚Р°С‚РѕС‡РЅРѕ РєРѕРЅС‚РµР№РЅРµСЂРѕРІ РґР»СЏ С…СЂР°РЅРµРЅРёСЏ.";
            case NOT_AUTHORIZED -> "Р Р°Р·РІРёРІР°С‚СЊ РїСЂРµРґРїСЂРёСЏС‚РёРµ РјРѕР¶РµС‚ С‚РѕР»СЊРєРѕ РІР»Р°РґРµР»РµС† РёР»Рё СѓРїСЂР°РІР»СЏСЋС‰РёР№.";
            case UNKNOWN_ENTERPRISE -> "РџСЂРµРґРїСЂРёСЏС‚РёРµ РЅРµ РЅР°Р№РґРµРЅРѕ.";
        };
    }

    static KingdomEnterpriseTierData load(CompoundTag root) {
        KingdomEnterpriseTierData data = new KingdomEnterpriseTierData();
        for (Tag tag : root.getList("Tiers", Tag.TAG_COMPOUND)) {
            CompoundTag entry = (CompoundTag) tag;
            if (!entry.hasUUID("Enterprise")) continue;
            EnterpriseTier tier = EnterpriseTier.byName(entry.getString("Tier"));
            if (tier != null) data.tiers.put(entry.getUUID("Enterprise"), tier);
        }
        CompoundTag limitTag = root.getCompound("Limits");
        for (EnterpriseTier tier : EnterpriseTier.values()) {
            if (!limitTag.contains(tier.name())) continue;
            CompoundTag entry = limitTag.getCompound(tier.name());
            data.limits.put(tier, new Limits(entry.getInt("Workplaces"), entry.getInt("WorkZoneRadius"),
                    entry.getInt("WarehouseSlots"), entry.getInt("EquipmentSlots"), entry.getInt("TradeBlockSlots")));
        }
        CompoundTag needTag = root.getCompound("Requirements");
        for (EnterpriseTier tier : EnterpriseTier.values()) {
            if (!needTag.contains(tier.name())) continue;
            CompoundTag entry = needTag.getCompound(tier.name());
            data.requirements.put(tier, new Requirements(entry.getInt("InteriorArea"),
                    entry.getInt("Equipment"), entry.getInt("Containers")));
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (Map.Entry<UUID, EnterpriseTier> entry : tiers.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Enterprise", entry.getKey());
            tag.putString("Tier", entry.getValue().name());
            list.add(tag);
        }
        root.put("Tiers", list);
        CompoundTag limitTag = new CompoundTag();
        for (Map.Entry<EnterpriseTier, Limits> entry : limits.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putInt("Workplaces", entry.getValue().workplaces());
            tag.putInt("WorkZoneRadius", entry.getValue().workZoneRadius());
            tag.putInt("WarehouseSlots", entry.getValue().warehouseSlots());
            tag.putInt("EquipmentSlots", entry.getValue().equipmentSlots());
            tag.putInt("TradeBlockSlots", entry.getValue().tradeBlockSlots());
            limitTag.put(entry.getKey().name(), tag);
        }
        root.put("Limits", limitTag);
        CompoundTag needTag = new CompoundTag();
        for (Map.Entry<EnterpriseTier, Requirements> entry : requirements.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putInt("InteriorArea", entry.getValue().interiorArea());
            tag.putInt("Equipment", entry.getValue().equipment());
            tag.putInt("Containers", entry.getValue().containers());
            needTag.put(entry.getKey().name(), tag);
        }
        root.put("Requirements", needTag);
        return root;
    }
}
