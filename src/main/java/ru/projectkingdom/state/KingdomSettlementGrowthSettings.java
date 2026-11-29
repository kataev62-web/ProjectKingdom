package ru.projectkingdom.state;

import java.util.EnumMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import ru.projectkingdom.settlement.KingdomSettlementGrowth;

/**
 * Настраиваемые размеры территорий и расстояния прав.
 *
 * <p>Значения хранятся на сервере и правятся администрацией, поэтому новый
 * уровень поселения или новое расстояние не требуют новой сборки мода.
 */
public final class KingdomSettlementGrowthSettings extends SavedData {
    public static final String KEY = "kingdom_settlement_growth_settings_v1";

    /** Начальная территория хутора — 64 чанка. */
    public static final int DEFAULT_HAMLET_CHUNKS = 64;
    public static final int DEFAULT_VILLAGE_CHUNKS = 144;
    public static final int DEFAULT_SETTLEMENT_CHUNKS = 256;
    public static final int DEFAULT_CITY_CHUNKS = 400;
    /** Расстояние, ближе которого нужно разрешение города, в чанках. */
    public static final int DEFAULT_CITY_PERMISSION_DISTANCE = 4;
    /** Расстояние, ближе которого нужно разрешение государства, в чанках. */
    public static final int DEFAULT_STATE_PERMISSION_DISTANCE = 8;
    /** Ставка налога по умолчанию: промилле. */
    public static final int DEFAULT_TAX_RATE = 0;

    private final Map<KingdomSettlementGrowth.Rank, Integer> territoryChunks =
            new EnumMap<>(KingdomSettlementGrowth.Rank.class);
    private int cityPermissionDistance = DEFAULT_CITY_PERMISSION_DISTANCE;
    private int statePermissionDistance = DEFAULT_STATE_PERMISSION_DISTANCE;
    private int defaultTaxRate = DEFAULT_TAX_RATE;
    private boolean peaceTerritory = true;

    public static KingdomSettlementGrowthSettings get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                KingdomSettlementGrowthSettings::load, KingdomSettlementGrowthSettings::new, KEY);
    }

    public KingdomSettlementGrowthSettings() {
        territoryChunks.put(KingdomSettlementGrowth.Rank.HAMLET, DEFAULT_HAMLET_CHUNKS);
        territoryChunks.put(KingdomSettlementGrowth.Rank.VILLAGE, DEFAULT_VILLAGE_CHUNKS);
        territoryChunks.put(KingdomSettlementGrowth.Rank.SETTLEMENT, DEFAULT_SETTLEMENT_CHUNKS);
        territoryChunks.put(KingdomSettlementGrowth.Rank.CITY, DEFAULT_CITY_CHUNKS);
    }

    /** Сколько чанков должно принадлежать поселению на этом уровне. */
    public int territoryChunks(KingdomSettlementGrowth.Rank rank) {
        if (rank == null) return DEFAULT_HAMLET_CHUNKS;
        return territoryChunks.getOrDefault(rank, DEFAULT_HAMLET_CHUNKS);
    }

    /** Изменение размера территории: значение вне допустимых границ отклоняется. */
    public boolean setTerritoryChunks(KingdomSettlementGrowth.Rank rank, int chunks) {
        if (rank == null || chunks < 1 || chunks > 4096) return false;
        territoryChunks.put(rank, chunks);
        setDirty();
        return true;
    }

    public int cityPermissionDistance() { return cityPermissionDistance; }

    public boolean setCityPermissionDistance(int chunks) {
        if (chunks < 0 || chunks > 64) return false;
        cityPermissionDistance = chunks;
        setDirty();
        return true;
    }

    public int statePermissionDistance() { return statePermissionDistance; }

    public boolean setStatePermissionDistance(int chunks) {
        if (chunks < 0 || chunks > 64) return false;
        statePermissionDistance = chunks;
        setDirty();
        return true;
    }

    /** Ставка налога в промилле: ноль означает, что налога нет. */
    public int defaultTaxRate() { return defaultTaxRate; }

    public boolean setDefaultTaxRate(int perMille) {
        if (perMille < 0 || perMille > 1000) return false;
        defaultTaxRate = perMille;
        setDirty();
        return true;
    }

    /** Включена ли мирная защита территории. */
    public boolean peaceTerritory() { return peaceTerritory; }

    public boolean setPeaceTerritory(boolean enabled) {
        peaceTerritory = enabled;
        setDirty();
        return true;
    }

    public static KingdomSettlementGrowthSettings load(CompoundTag root) {
        KingdomSettlementGrowthSettings settings = new KingdomSettlementGrowthSettings();
        CompoundTag ranks = root.getCompound("Territory");
        for (KingdomSettlementGrowth.Rank rank : KingdomSettlementGrowth.Rank.values()) {
            if (ranks.contains(rank.name()))
                settings.territoryChunks.put(rank, ranks.getInt(rank.name()));
        }
        if (root.contains("CityDistance")) settings.cityPermissionDistance = root.getInt("CityDistance");
        if (root.contains("StateDistance")) settings.statePermissionDistance = root.getInt("StateDistance");
        if (root.contains("TaxRate")) settings.defaultTaxRate = root.getInt("TaxRate");
        if (root.contains("Peace")) settings.peaceTerritory = root.getBoolean("Peace");
        return settings;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        CompoundTag ranks = new CompoundTag();
        for (var entry : territoryChunks.entrySet()) ranks.putInt(entry.getKey().name(), entry.getValue());
        root.put("Territory", ranks);
        root.putInt("CityDistance", cityPermissionDistance);
        root.putInt("StateDistance", statePermissionDistance);
        root.putInt("TaxRate", defaultTaxRate);
        root.putBoolean("Peace", peaceTerritory);
        return root;
    }
}
