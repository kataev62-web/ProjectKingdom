package ru.projectkingdom.state;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Единый реестр поселений Project Kingdom.
 *
 * <p>Каждое поселение — собственное, MCA или Living Villages — получает
 * один постоянный идентификатор. Реестр не меняет поведение чужих модов:
 * он только хранит юридическую привязку (территория, население, здания,
 * государство) и отдаёт её по запросу.
 *
 * <p>Дубликаты невозможны на уровне самого реестра: одна и та же внешняя
 * деревня не может быть зарегистрирована дважды, и на одном чанке не может
 * стоять два поселения.
 */
public final class KingdomSettlementDirectory extends SavedData {
    public static final String KEY = "kingdom_settlement_directory_v1";
    /** Version 2 adds the level of a settlement; version 1 saves load unchanged. */
    public static final int DATA_VERSION = 2;

    /** Источник поселения. */
    public enum Source {
        KINGDOM("Project Kingdom"),
        MCA("Minecraft Comes Alive"),
        LIVING_VILLAGES("Recruits: Living Villages"),
        TOWNSTEAD("Townstead"),
        EXTERNAL("Внешнее поселение");
        private final String title;
        Source(String title) { this.title = title; }
        public String title() { return title; }
    }

    /** Запись реестра. */
    public record Entry(UUID id, Source source, String externalId, String name,
                        String dimension, int chunkX, int chunkZ, UUID townId,
                        UUID stateId, long registeredAt) {}

    /** Внешняя привязка: идентификатор чужого мода и постоянный идентификатор. */
    public record Binding(UUID id, Source source, String externalId, String name,
                          UUID stateId, long boundAt) {}

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();
    private final Map<String, UUID> externalIndex = new LinkedHashMap<>();
    private final Map<String, UUID> chunkIndex = new LinkedHashMap<>();
    private final Map<UUID, Integer> population = new LinkedHashMap<>();
    private final Map<UUID, Integer> buildings = new LinkedHashMap<>();
    private final Map<UUID, Set<String>> borderChunks = new LinkedHashMap<>();
    /** The level of a settlement: the town hall of the Kingdom reports it. */
    private final Map<UUID, String> levels = new LinkedHashMap<>();
    /** The duplicates that were merged into a legal settlement of a town. */
    private final Map<UUID, UUID> merged = new LinkedHashMap<>();
    private transient MinecraftServer runtimeServer;

    public static KingdomSettlementDirectory get(MinecraftServer server) {
        KingdomSettlementDirectory data = server.overworld().getDataStorage()
                .computeIfAbsent(KingdomSettlementDirectory::load, KingdomSettlementDirectory::new, KEY);
        data.runtimeServer = server;
        return data;
    }

    public MinecraftServer runtimeServer() { return runtimeServer; }
    public int dataVersion() { return DATA_VERSION; }

    // ---------------------------------------------------------------- чтение

    public Collection<Entry> entries() { return List.copyOf(entries.values()); }
    public Entry entry(UUID id) { return id == null ? null : entries.get(id); }

    /**
     * The settlements that are not a duplicate of another settlement.
     *
     * <p>A merged duplicate keeps its record, so the history of its families,
     * of its enterprises and of its property is never lost. It is only counted
     * once, in the legal settlement of its town.
     */
    public Collection<Entry> visibleEntries() {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries.values())
            if (!merged.containsKey(entry.id())) result.add(entry);
        return List.copyOf(result);
    }

    /**
     * Marks a duplicate settlement as merged into the legal settlement of its town.
     *
     * <p>Nothing is deleted and nothing is moved: the population, the buildings
     * and the territory of the duplicate are counted once, in the legal
     * settlement, and the duplicate itself stays in the registry.
     */
    public boolean mergeInto(UUID duplicateId, UUID legalId) {
        if (duplicateId == null || legalId == null || duplicateId.equals(legalId)) return false;
        if (!entries.containsKey(duplicateId) || !entries.containsKey(legalId)) return false;
        if (merged.containsKey(duplicateId)) return false;
        merged.put(duplicateId, legalId);
        setDirty();
        return true;
    }

    /** The legal settlement a duplicate was merged into. */
    public UUID mergedInto(UUID id) { return id == null ? null : merged.get(id); }

    /** True when the settlement is a duplicate of a legal settlement. */
    public boolean isMerged(UUID id) { return id != null && merged.containsKey(id); }

    /** The duplicates that were merged into the given legal settlement. */
    public List<Entry> mergedEntries(UUID legalId) {
        List<Entry> result = new ArrayList<>();
        if (legalId == null) return List.copyOf(result);
        for (var pair : merged.entrySet())
            if (pair.getValue().equals(legalId) && entries.containsKey(pair.getKey()))
                result.add(entries.get(pair.getKey()));
        return List.copyOf(result);
    }

    /** Постоянный идентификатор поселения по внешнему идентификатору мода. */
    public UUID idOfExternal(Source source, String externalId) {
        if (source == null || externalId == null) return null;
        return externalIndex.get(externalKey(source, externalId));
    }

    /** Постоянный идентификатор поселения, стоящего на чанке. */
    public UUID idAtChunk(String dimension, int chunkX, int chunkZ) {
        return chunkIndex.get(chunkKey(dimension, chunkX, chunkZ));
    }

    public int population(UUID id) { return population.getOrDefault(id, 0); }
    public int buildingCount(UUID id) { return buildings.getOrDefault(id, 0); }

    /** Чанки, о которых внешнее поселение сообщило как о своих границах. */
    public Set<String> reportedBorders(UUID id) {
        Set<String> chunks = borderChunks.get(id);
        return chunks == null ? Set.of() : Set.copyOf(chunks);
    }

    /** Уровень поселения: хутор, деревня, посёлок или город. */
    public String level(UUID id) {
        String value = levels.get(id);
        return value == null ? "" : value;
    }

    /**
     * Синхронизация названия поселения: одно поселение — одно название.
     *
     * <p>Ратуша Kingdom — центр управления, поэтому её название становится
     * названием поселения во всех источниках, включая карту и чертёж MCA.
     */
    public boolean rename(UUID settlementId, String name) {
        Entry entry = entries.get(settlementId);
        if (entry == null || name == null) return false;
        String clean = name.strip();
        if (clean.isEmpty() || clean.equals(entry.name())) return false;
        entries.put(settlementId, new Entry(entry.id(), entry.source(), entry.externalId(), clean,
                entry.dimension(), entry.chunkX(), entry.chunkZ(), entry.townId(),
                entry.stateId(), entry.registeredAt()));
        setDirty();
        return true;
    }

    /**
     * Синхронизация уровня поселения.
     *
     * <p>Уровень считается по реальным данным — числу жителей, зданий и
     * территории, — и не выдаётся вместе с названием извне.
     */
    public boolean reportLevel(UUID settlementId, String level) {
        if (settlementId == null || !entries.containsKey(settlementId)) return false;
        String clean = level == null ? "" : level.strip();
        if (clean.isEmpty()) return false;
        if (clean.equals(levels.put(settlementId, clean))) return false;
        setDirty();
        return true;
    }

    // ------------------------------------------------------------ изменение

    /**
     * Регистрация поселения Kingdom.
     *
     * <p>Идентификатор выдаётся один раз и не меняется: пересоздание
     * поселения не должно ломать ссылки на него.
     */
    public boolean register(UUID id, String name, String dimension, int chunkX, int chunkZ,
                            UUID townId, long now) {
        if (id == null || name == null || dimension == null) return false;
        if (entries.containsKey(id)) return false;
        if (chunkIndex.containsKey(chunkKey(dimension, chunkX, chunkZ))) return false;
        if (townId != null) {
            // One town keeps one settlement: a second registration is refused.
            for (Entry other : entries.values())
                if (townId.equals(other.townId())) return false;
        }
        Entry entry = new Entry(id, Source.KINGDOM, id.toString(), name.strip(), dimension,
                chunkX, chunkZ, townId, null, now);
        entries.put(id, entry);
        externalIndex.put(externalKey(Source.KINGDOM, id.toString()), id);
        chunkIndex.put(chunkKey(dimension, chunkX, chunkZ), id);
        setDirty();
        return true;
    }

    /**
     * Привязка внешнего поселения.
     *
     * <p>Вызывающий код (интеграция MCA или Living Villages) приносит только
     * идентификатор и положение. Внутреннее поведение чужих модов не
     * затрагивается: реестр хранит только привязку.
     */
    public boolean bindExternal(Source source, String externalId, String name,
                                String dimension, int chunkX, int chunkZ, UUID townId, long now) {
        if (source == null || Source.KINGDOM == source || externalId == null) return false;
        if (externalId.isBlank() || dimension == null) return false;
        String external = externalKey(source, externalId);
        UUID existing = externalIndex.get(external);
        if (existing != null) {
            // The same external settlement is never registered twice.
            Entry entry = entries.get(existing);
            return entry != null && entry.townId() != null && entry.townId().equals(townId);
        }
        String chunk = chunkKey(dimension, chunkX, chunkZ);
        if (chunkIndex.containsKey(chunk)) return false;
        UUID id = UUID.randomUUID();
        entries.put(id, new Entry(id, source, externalId, name == null ? "" : name.strip(),
                dimension, chunkX, chunkZ, townId, null, now));
        externalIndex.put(external, id);
        chunkIndex.put(chunk, id);
        setDirty();
        return true;
    }

    /** Add another mod identity to a legal record without moving residents or property. */
    public boolean linkExternal(UUID legalId, Source source, String externalId) {
        if (legalId == null || !entries.containsKey(legalId) || source == null
                || source == Source.KINGDOM || externalId == null || externalId.isBlank()) return false;
        String key = externalKey(source, externalId);
        UUID owner = externalIndex.get(key);
        if (owner != null) {
            if (owner.equals(legalId)) return true;
            // The previous owner is a duplicate that was merged into this legal
            // settlement: the external identity now points to the legal one.
            if (!legalId.equals(merged.get(owner))) return false;
            externalIndex.put(key, legalId);
            setDirty();
            return true;
        }
        externalIndex.put(key, legalId);
        setDirty();
        return true;
    }

    /** Привязка поселения к городу Kingdom: у одного города одно поселение. */
    public boolean attachTown(UUID settlementId, UUID townId) {
        Entry entry = entries.get(settlementId);
        if (entry == null || townId == null) return false;
        if (entry.townId() != null) return entry.townId().equals(townId);
        for (Entry other : entries.values())
            if (other.townId() != null && other.townId().equals(townId)
                    && !other.id().equals(settlementId)) return false;
        entries.put(settlementId, new Entry(entry.id(), entry.source(), entry.externalId(),
                entry.name(), entry.dimension(), entry.chunkX(), entry.chunkZ(), townId,
                entry.stateId(), entry.registeredAt()));
        setDirty();
        return true;
    }

    /** Привязка поселения к государству. */
    public boolean attachState(UUID settlementId, UUID stateId) {
        Entry entry = entries.get(settlementId);
        if (entry == null) return false;
        entries.put(settlementId, new Entry(entry.id(), entry.source(), entry.externalId(),
                entry.name(), entry.dimension(), entry.chunkX(), entry.chunkZ(), entry.townId(),
                stateId, entry.registeredAt()));
        setDirty();
        return true;
    }

    /** Синхронизация населения: сообщает внешняя интеграция. */
    public boolean reportPopulation(UUID settlementId, int count) {
        if (settlementId == null || !entries.containsKey(settlementId)) return false;
        if (count < 0 || count > 1_000_000) return false;
        population.put(settlementId, count);
        setDirty();
        return true;
    }

    /** Синхронизация числа зарегистрированных зданий. */
    public boolean reportBuildings(UUID settlementId, int count) {
        if (settlementId == null || !entries.containsKey(settlementId)) return false;
        if (count < 0 || count > 1_000_000) return false;
        buildings.put(settlementId, count);
        setDirty();
        return true;
    }

    /** Синхронизация границ: сообщает внешняя интеграция, реестр только хранит. */
    public boolean reportBorders(UUID settlementId, Collection<String> chunkKeys) {
        if (settlementId == null || !entries.containsKey(settlementId)) return false;
        if (chunkKeys == null) return false;
        Set<String> clean = new LinkedHashSet<>();
        for (String key : chunkKeys) if (key != null && !key.isBlank()) clean.add(key.strip());
        borderChunks.put(settlementId, clean);
        setDirty();
        return true;
    }

    /** Перенос поселения на другой чанк: старый индекс освобождается. */
    public boolean relocate(UUID settlementId, String dimension, int chunkX, int chunkZ) {
        Entry entry = entries.get(settlementId);
        if (entry == null || dimension == null) return false;
        String chunk = chunkKey(dimension, chunkX, chunkZ);
        UUID occupant = chunkIndex.get(chunk);
        if (occupant != null && !occupant.equals(settlementId)) return false;
        chunkIndex.remove(chunkKey(entry.dimension(), entry.chunkX(), entry.chunkZ()));
        entries.put(settlementId, new Entry(entry.id(), entry.source(), entry.externalId(),
                entry.name(), dimension, chunkX, chunkZ, entry.townId(), entry.stateId(),
                entry.registeredAt()));
        chunkIndex.put(chunk, settlementId);
        setDirty();
        return true;
    }

    // ------------------------------------------------------------- ключи

    private static String externalKey(Source source, String externalId) {
        return source.name() + "|" + externalId;
    }

    private static String chunkKey(String dimension, int x, int z) {
        return dimension + "|" + x + "|" + z;
    }

    // ------------------------------------------------------- сохранение

    public static KingdomSettlementDirectory load(CompoundTag root) {
        KingdomSettlementDirectory data = new KingdomSettlementDirectory();
        ListTag rows = root.getList("Entries", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag row = rows.getCompound(i);
            if (!row.hasUUID("Id")) continue;
            UUID id = row.getUUID("Id");
            Source source = parseSource(row.getString("Source"));
            if (source == null) continue;
            String externalId = row.getString("External");
            String dimension = row.getString("Dimension");
            int chunkX = row.getInt("X"), chunkZ = row.getInt("Z");
            UUID townId = row.hasUUID("Town") ? row.getUUID("Town") : null;
            UUID stateId = row.hasUUID("State") ? row.getUUID("State") : null;
            data.entries.put(id, new Entry(id, source, externalId, row.getString("Name"),
                    dimension, chunkX, chunkZ, townId, stateId, row.getLong("At")));
            if (!externalId.isEmpty())
                data.externalIndex.put(externalKey(source, externalId), id);
            data.chunkIndex.put(chunkKey(dimension, chunkX, chunkZ), id);
            if (row.contains("Population")) data.population.put(id, row.getInt("Population"));
            if (row.contains("Buildings")) data.buildings.put(id, row.getInt("Buildings"));
            if (row.contains("Borders")) {
                ListTag borders = row.getList("Borders", Tag.TAG_STRING);
                Set<String> keys = new LinkedHashSet<>();
                for (int b = 0; b < borders.size(); b++) keys.add(borders.getString(b));
                data.borderChunks.put(id, keys);
            }
            if (row.contains("Level")) data.levels.put(id, row.getString("Level"));
        }
        // The merges are restored before the aliases: an alias of a merged
        // duplicate may only point to its legal settlement.
        for (Tag mergedTag : root.getList("Merged", Tag.TAG_COMPOUND)) {
            CompoundTag pair = (CompoundTag)mergedTag;
            if (pair.hasUUID("Duplicate") && pair.hasUUID("Legal"))
                data.mergeInto(pair.getUUID("Duplicate"),pair.getUUID("Legal"));
        }
        for (Tag aliasTag : root.getList("Aliases", Tag.TAG_COMPOUND)) {
            CompoundTag alias = (CompoundTag)aliasTag;
            Source source = parseSource(alias.getString("Source"));
            if (source != null && alias.hasUUID("Legal"))
                data.linkExternal(alias.getUUID("Legal"),source,alias.getString("External"));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag rows = new ListTag();
        for (Entry entry : entries.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", entry.id());
            row.putString("Source", entry.source().name());
            row.putString("External", entry.externalId());
            row.putString("Name", entry.name());
            row.putString("Dimension", entry.dimension());
            row.putInt("X", entry.chunkX());
            row.putInt("Z", entry.chunkZ());
            if (entry.townId() != null) row.putUUID("Town", entry.townId());
            if (entry.stateId() != null) row.putUUID("State", entry.stateId());
            row.putLong("At", entry.registeredAt());
            if (population.containsKey(entry.id())) row.putInt("Population", population.get(entry.id()));
            if (buildings.containsKey(entry.id())) row.putInt("Buildings", buildings.get(entry.id()));
            if (levels.containsKey(entry.id())) row.putString("Level", levels.get(entry.id()));
            Set<String> borders = borderChunks.get(entry.id());
            if (borders != null && !borders.isEmpty()) {
                ListTag list = new ListTag();
                for (String key : borders) list.add(net.minecraft.nbt.StringTag.valueOf(key));
                row.put("Borders", list);
            }
            rows.add(row);
        }
        ListTag aliases = new ListTag();
        for (var alias : externalIndex.entrySet()) {
            int split = alias.getKey().indexOf('|');
            if (split < 0 || !entries.containsKey(alias.getValue())) continue;
            Source source = parseSource(alias.getKey().substring(0,split));
            if (source == null || source == Source.KINGDOM) continue;
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Legal",alias.getValue());
            tag.putString("Source",source.name());
            tag.putString("External",alias.getKey().substring(split+1));
            aliases.add(tag);
        }
        root.put("Aliases",aliases);
        ListTag merges = new ListTag();
        for (var pair : merged.entrySet()) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Duplicate",pair.getKey());
            tag.putUUID("Legal",pair.getValue());
            merges.add(tag);
        }
        root.put("Merged",merges);
        root.put("Entries", rows);
        root.putInt("DataVersion", DATA_VERSION);
        return root;
    }

    private static Source parseSource(String value) {
        try {
            return Source.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }

    /** Список поселений государства — для книг и карт. */
    public List<Entry> entriesOfState(UUID stateId) {
        List<Entry> result = new ArrayList<>();
        for (Entry entry : entries.values())
            if (entry.stateId() != null && entry.stateId().equals(stateId)) result.add(entry);
        return List.copyOf(result);
    }
}
