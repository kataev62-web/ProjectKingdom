package ru.projectkingdom.state;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Постоянное хранилище государств, их границ, должностей, гражданства,
 * законов, отношений и обязательств.
 *
 * <p>Денег здесь нет: казначейство государства живёт внутри банковской
 * системы (резерв столицы), поэтому в этом классе невозможно появиться
 * новый денежный счёт. Хранилище только описывает права и обязательства.
 *
 * <p>Все изменения проверяются до первой записи: операция либо применяется
 * целиком, либо не меняет ничего.
 */
public final class KingdomStateData extends SavedData {
    public static final String KEY = "kingdom_states_v1";
    public static final int DATA_VERSION = 1;

    /** Государственные должности. */
    public enum Office {
        CHANCELLOR("Канцлер"),
        TREASURER("Казначей"),
        MINISTER_OF_LAW("Министр права"),
        MINISTER_OF_WAR("Министр войны"),
        TAX_COLLECTOR("Сборщик налогов"),
        HERALD("Глашатай");
        private final String title;
        Office(String title) { this.title = title; }
        public String title() { return title; }
    }

    /** Отношения между государствами. */
    public enum Relation { NEUTRAL, TRADE, ALLY, VASSAL, WAR, ARMISTICE }

    /** Предмет обязательства. */
    public enum ObligationKind {
        TRIBUTE("Государственная дань"),
        TAX("Налог"),
        RENT("Арендная плата"),
        DEBT("Задолженность"),
        WAR_CONTRIBUTION("Военный сбор"),
        CONSTRUCTION_FUNDING("Финансирование стройки"),
        WAGES("Зарплаты чиновников"), REPARATIONS("Репарации");
        private final String title;
        ObligationKind(String title) { this.title = title; }
        public String title() { return title; }
    }

    /** Состояние обязательства. */
    public enum ObligationStatus { OPEN, PAID, OVERDUE, CANCELLED }

    /** Способ доставки дани и налогов. */
    public enum Delivery {
        CARAVAN("Собственный обоз"),
        ROYAL_COLLECTOR("Королевский сборщик");
        private final String title;
        Delivery(String title) { this.title = title; }
        public String title() { return title; }
    }

    /** Само государство. */
    public record State(UUID id, String name, UUID capitalTown, UUID ruler,
                        String coatOfArms, long foundedAt, long updatedAt) {}

    /** Должность государства и еёholder. */
    public record OfficeHolder(UUID stateId, Office office, UUID holder, long appointedAt) {}

    /** Гражданство. */
    public record Citizen(UUID stateId, UUID player, long grantedAt) {}

    /** Значение закона. */
    public record LawSetting(UUID stateId, KingdomStateLaws.Law law, String value, long updatedAt) {}

    /** Отношение двух государств. */
    public record StateRelation(UUID left, UUID right, Relation relation, long since) {}

    /** Обязательство государства. */
    public record Obligation(UUID id, UUID stateId, ObligationKind kind, UUID debtor,
                             UUID creditor, long copper, long dueAt,
                             ObligationStatus status, Delivery delivery) {}

    /** Принадлежность чанка государству. */
    public record Border(String dimension, int x, int z, UUID stateId) {}

    private final Map<UUID, State> states = new LinkedHashMap<>();
    private final Map<String, OfficeHolder> offices = new LinkedHashMap<>();
    private final Map<String, Citizen> citizens = new LinkedHashMap<>();
    private final Map<String, LawSetting> laws = new LinkedHashMap<>();
    private final Map<String, StateRelation> relations = new LinkedHashMap<>();
    private final Map<UUID, Obligation> obligations = new LinkedHashMap<>();
    private final Map<String, UUID> borders = new LinkedHashMap<>();
    private transient MinecraftServer runtimeServer;

    public static KingdomStateData get(MinecraftServer server) {
        KingdomStateData data = server.overworld().getDataStorage()
                .computeIfAbsent(KingdomStateData::load, KingdomStateData::new, KEY);
        data.runtimeServer = server;
        return data;
    }

    public MinecraftServer runtimeServer() { return runtimeServer; }

    public int dataVersion() { return DATA_VERSION; }

    // ---------------------------------------------------------------- чтение

    public Collection<State> states() { return List.copyOf(states.values()); }
    public State stateById(UUID id) { return id == null ? null : states.get(id); }
    public State stateByName(String name) {
        if (name == null) return null;
        for (State state : states.values())
            if (state.name().equalsIgnoreCase(name.strip())) return state;
        return null;
    }

    public OfficeHolder office(UUID stateId, Office office) {
        return office == null ? null : offices.get(officeKey(stateId, office));
    }

    public List<OfficeHolder> offices(UUID stateId) {
        List<OfficeHolder> result = new ArrayList<>();
        for (OfficeHolder holder : offices.values())
            if (holder.stateId().equals(stateId)) result.add(holder);
        result.sort(Comparator.comparing(holder -> holder.office().name()));
        return List.copyOf(result);
    }

    public Citizen citizenship(UUID stateId, UUID player) {
        return player == null ? null : citizens.get(citizenKey(stateId, player));
    }

    public List<Citizen> citizens(UUID stateId) {
        List<Citizen> result = new ArrayList<>();
        for (Citizen citizen : citizens.values())
            if (citizen.stateId().equals(stateId)) result.add(citizen);
        result.sort(Comparator.comparing(citizen -> citizen.player().toString()));
        return List.copyOf(result);
    }

    public boolean isCitizen(UUID stateId, UUID player) { return citizenship(stateId, player) != null; }

    public LawSetting law(UUID stateId, KingdomStateLaws.Law law) {
        return law == null ? null : laws.get(lawKey(stateId, law));
    }

    /** Значение закона или значение по умолчанию, если закон не задан. */
    public String lawValue(UUID stateId, KingdomStateLaws.Law law) {
        LawSetting setting = law(stateId, law);
        if (setting == null) return law == null ? null : law.fallback();
        return law.normalize(setting.value());
    }

    public List<LawSetting> laws(UUID stateId) {
        List<LawSetting> result = new ArrayList<>();
        for (LawSetting setting : laws.values())
            if (setting.stateId().equals(stateId)) result.add(setting);
        result.sort(Comparator.comparing(setting -> setting.law().name()));
        return List.copyOf(result);
    }

    public StateRelation relation(UUID left, UUID right) {
        if (left == null || right == null || left.equals(right)) return null;
        return relations.get(relationKey(left, right));
    }

    public Relation relationKind(UUID left, UUID right) {
        StateRelation relation = relation(left, right);
        return relation == null ? Relation.NEUTRAL : relation.relation();
    }

    public List<StateRelation> relations(UUID stateId) {
        List<StateRelation> result = new ArrayList<>();
        for (StateRelation relation : relations.values())
            if (relation.left().equals(stateId) || relation.right().equals(stateId)) result.add(relation);
        return List.copyOf(result);
    }

    public Collection<Obligation> obligations() { return List.copyOf(obligations.values()); }

    public Obligation obligation(UUID id) { return id == null ? null : obligations.get(id); }

    public List<Obligation> obligations(UUID stateId, ObligationStatus status) {
        List<Obligation> result = new ArrayList<>();
        for (Obligation obligation : obligations.values())
            if (obligation.stateId().equals(stateId)
                    && (status == null || obligation.status() == status)) result.add(obligation);
        result.sort(Comparator.comparing(Obligation::dueAt));
        return List.copyOf(result);
    }

    /** Государство, которому принадлежит чанк, или null. */
    public UUID borderOwner(String dimension, int x, int z) {
        return dimension == null ? null : borders.get(borderKey(dimension, x, z));
    }

    public List<Border> borders(UUID stateId) {
        List<Border> result = new ArrayList<>();
        for (Map.Entry<String, UUID> entry : borders.entrySet()) {
            if (!entry.getValue().equals(stateId)) continue;
            int split = entry.getKey().indexOf('|');
            String dimension = entry.getKey().substring(0, split);
            String[] rest = entry.getKey().substring(split + 1).split("\\|");
            if (rest.length != 2) continue;
            try {
                result.add(new Border(dimension, Integer.parseInt(rest[0]), Integer.parseInt(rest[1]),
                        stateId));
            } catch (NumberFormatException invalid) {
                // A damaged index entry is skipped instead of breaking the whole read.
            }
        }
        return List.copyOf(result);
    }

    public int borderSize(UUID stateId) {
        int count = 0;
        for (UUID owner : borders.values()) if (owner.equals(stateId)) count++;
        return count;
    }

    // ------------------------------------------------------------ изменение

    /** Создаёт государство. Имя уникально, правитель обязателен. */
    public boolean createState(UUID id, String name, UUID capitalTown, UUID ruler,
                               String coatOfArms, long now) {
        if (id == null || ruler == null || name == null) return false;
        String title = name.strip();
        if (title.isEmpty() || title.length() > 48) return false;
        if (stateByName(title) != null) return false;
        states.put(id, new State(id, title, capitalTown, ruler,
                coatOfArms == null ? "" : coatOfArms.strip(), now, now));
        setDirty();
        return true;
    }

    public boolean renameState(UUID stateId, String name) {
        State state = states.get(stateId);
        if (state == null || name == null) return false;
        String title = name.strip();
        if (title.isEmpty() || title.length() > 48) return false;
        State other = stateByName(title);
        if (other != null && !other.id().equals(stateId)) return false;
        states.put(stateId, new State(state.id(), title, state.capitalTown(), state.ruler(),
                state.coatOfArms(), state.foundedAt(), System.currentTimeMillis()));
        setDirty();
        return true;
    }

    public boolean setCoatOfArms(UUID stateId, String coatOfArms) {
        State state = states.get(stateId);
        if (state == null) return false;
        String value = coatOfArms == null ? "" : coatOfArms.strip();
        if (value.length() > 64) return false;
        states.put(stateId, new State(state.id(), state.name(), state.capitalTown(), state.ruler(),
                value, state.foundedAt(), System.currentTimeMillis()));
        setDirty();
        return true;
    }

    public boolean setCapital(UUID stateId, UUID townId) {
        State state = states.get(stateId);
        if (state == null || townId == null) return false;
        states.put(stateId, new State(state.id(), state.name(), townId, state.ruler(),
                state.coatOfArms(), state.foundedAt(), System.currentTimeMillis()));
        setDirty();
        return true;
    }

    /** Передача власти: новый правитель обязан быть гражданином государства. */
    public boolean transferPower(UUID stateId, UUID newRuler) {
        State state = states.get(stateId);
        if (state == null || newRuler == null || newRuler.equals(state.ruler())) return false;
        if (!isCitizen(stateId, newRuler)) return false;
        states.put(stateId, new State(state.id(), state.name(), state.capitalTown(), newRuler,
                state.coatOfArms(), state.foundedAt(), System.currentTimeMillis()));
        setDirty();
        return true;
    }

    /** Назначение чиновника. Должность занимает один человек. */
    public boolean appointOffice(UUID stateId, Office office, UUID holder, long now) {
        if (stateId == null || office == null || holder == null) return false;
        if (!states.containsKey(stateId)) return false;
        if (!isCitizen(stateId, holder)) return false;
        offices.put(officeKey(stateId, office), new OfficeHolder(stateId, office, holder, now));
        setDirty();
        return true;
    }

    /** Увольнение чиновника: права отзываются немедленно, должность освобождается. */
    public boolean dismissOffice(UUID stateId, Office office) {
        if (stateId == null || office == null) return false;
        if (offices.remove(officeKey(stateId, office)) == null) return false;
        setDirty();
        return true;
    }

    public boolean grantCitizenship(UUID stateId, UUID player, long now) {
        if (stateId == null || player == null || !states.containsKey(stateId)) return false;
        citizens.put(citizenKey(stateId, player), new Citizen(stateId, player, now));
        setDirty();
        return true;
    }

    /** Лишение гражданства: должности теряются вместе с гражданством. */
    public boolean revokeCitizenship(UUID stateId, UUID player) {
        if (stateId == null || player == null) return false;
        if (citizens.remove(citizenKey(stateId, player)) == null) return false;
        offices.values().removeIf(holder ->
                holder.stateId().equals(stateId) && holder.holder().equals(player));
        setDirty();
        return true;
    }

    /** Установка закона: неизвестное значение отклоняется. */
    public boolean setLaw(UUID stateId, KingdomStateLaws.Law law, String value, long now) {
        if (stateId == null || law == null || value == null) return false;
        if (!states.containsKey(stateId)) return false;
        if (!law.accepts(value)) return false;
        laws.put(lawKey(stateId, law), new LawSetting(stateId, law, law.normalize(value), now));
        setDirty();
        return true;
    }

    /** Отношение между государствами: симметрично и нормировано. */
    public boolean setRelation(UUID left, UUID right, Relation relation, long now) {
        if (left == null || right == null || relation == null || left.equals(right)) return false;
        if (!states.containsKey(left) || !states.containsKey(right)) return false;
        relations.put(relationKey(left, right), new StateRelation(left, right, relation, now));
        setDirty();
        return true;
    }

    public boolean removeRelation(UUID left, UUID right) {
        if (left == null || right == null) return false;
        if (relations.remove(relationKey(left, right)) == null) return false;
        setDirty();
        return true;
    }

    /** Создание обязательства. Деньги не создаются: обязательство только записывает долг. */
    public boolean createObligation(UUID id, UUID stateId, ObligationKind kind, UUID debtor,
                                    UUID creditor, long copper, long dueAt, Delivery delivery,
                                    long now) {
        if (id == null || stateId == null || kind == null || debtor == null) return false;
        if (!states.containsKey(stateId)) return false;
        if (copper <= 0 || copper > 1_000_000_000L) return false;
        if (obligations.containsKey(id)) return false;
        obligations.put(id, new Obligation(id, stateId, kind, debtor, creditor, copper, dueAt,
                ObligationStatus.OPEN, delivery == null ? Delivery.CARAVAN : delivery));
        setDirty();
        return true;
    }

    /** Закрытие обязательства: факт оплаты подтверждает вызывающий код. */
    public boolean closeObligation(UUID id, ObligationStatus status) {
        Obligation obligation = obligations.get(id);
        if (obligation == null || status == null) return false;
        if (obligation.status() != ObligationStatus.OPEN
                && obligation.status() != ObligationStatus.OVERDUE) return false;
        obligations.put(id, new Obligation(obligation.id(), obligation.stateId(), obligation.kind(),
                obligation.debtor(), obligation.creditor(), obligation.copper(), obligation.dueAt(),
                status, obligation.delivery()));
        setDirty();
        return true;
    }

    /**
     * Присоединение чанка к государству.
     *
     * <p>Чужой чанк не перехватывается: граница государства никогда не
     * отбирает землю другого государства или города.
     */
    public boolean claimBorder(String dimension, int x, int z, UUID stateId) {
        if (dimension == null || stateId == null || !states.containsKey(stateId)) return false;
        String key = borderKey(dimension, x, z);
        UUID existing = borders.get(key);
        if (existing != null) return existing.equals(stateId);
        borders.put(key, stateId);
        setDirty();
        return true;
    }

    /** Освобождение чанка: только владелец границы может её снять. */
    public boolean releaseBorder(String dimension, int x, int z, UUID stateId) {
        if (dimension == null || stateId == null) return false;
        String key = borderKey(dimension, x, z);
        if (!stateId.equals(borders.get(key))) return false;
        borders.remove(key);
        setDirty();
        return true;
    }

    // ------------------------------------------------------------- ключи

    private static String officeKey(UUID stateId, Office office) {
        return stateId + "|" + office.name();
    }

    private static String citizenKey(UUID stateId, UUID player) {
        return stateId + "|" + player;
    }

    private static String lawKey(UUID stateId, KingdomStateLaws.Law law) {
        return stateId + "|" + law.name();
    }

    private static String relationKey(UUID left, UUID right) {
        String a = left.toString(), b = right.toString();
        return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
    }

    private static String borderKey(String dimension, int x, int z) {
        return dimension + "|" + x + "|" + z;
    }

    // ------------------------------------------------------- сохранение

    public static KingdomStateData load(CompoundTag root) {
        KingdomStateData data = new KingdomStateData();
        ListTag stateRows = root.getList("States", Tag.TAG_COMPOUND);
        for (int i = 0; i < stateRows.size(); i++) {
            CompoundTag row = stateRows.getCompound(i);
            if (!row.hasUUID("Id")) continue;
            UUID id = row.getUUID("Id");
            String name = row.getString("Name");
            UUID capital = row.hasUUID("Capital") ? row.getUUID("Capital") : null;
            UUID ruler = row.hasUUID("Ruler") ? row.getUUID("Ruler") : null;
            data.states.put(id, new State(id, name, capital, ruler, row.getString("CoatOfArms"),
                    row.getLong("FoundedAt"), row.getLong("UpdatedAt")));
        }
        ListTag officeRows = root.getList("Offices", Tag.TAG_COMPOUND);
        for (int i = 0; i < officeRows.size(); i++) {
            CompoundTag row = officeRows.getCompound(i);
            if (!row.hasUUID("State") || !row.hasUUID("Holder")) continue;
            Office office = parseOffice(row.getString("Office"));
            if (office == null) continue;
            UUID stateId = row.getUUID("State");
            data.offices.put(officeKey(stateId, office),
                    new OfficeHolder(stateId, office, row.getUUID("Holder"), row.getLong("At")));
        }
        ListTag citizenRows = root.getList("Citizens", Tag.TAG_COMPOUND);
        for (int i = 0; i < citizenRows.size(); i++) {
            CompoundTag row = citizenRows.getCompound(i);
            if (!row.hasUUID("State") || !row.hasUUID("Player")) continue;
            UUID stateId = row.getUUID("State"), player = row.getUUID("Player");
            data.citizens.put(citizenKey(stateId, player),
                    new Citizen(stateId, player, row.getLong("At")));
        }
        ListTag lawRows = root.getList("Laws", Tag.TAG_COMPOUND);
        for (int i = 0; i < lawRows.size(); i++) {
            CompoundTag row = lawRows.getCompound(i);
            if (!row.hasUUID("State")) continue;
            KingdomStateLaws.Law law = parseLaw(row.getString("Law"));
            if (law == null) continue;
            UUID stateId = row.getUUID("State");
            data.laws.put(lawKey(stateId, law), new LawSetting(stateId, law,
                    law.normalize(row.getString("Value")), row.getLong("At")));
        }
        ListTag relationRows = root.getList("Relations", Tag.TAG_COMPOUND);
        for (int i = 0; i < relationRows.size(); i++) {
            CompoundTag row = relationRows.getCompound(i);
            if (!row.hasUUID("Left") || !row.hasUUID("Right")) continue;
            Relation relation = parseRelation(row.getString("Relation"));
            if (relation == null) continue;
            UUID left = row.getUUID("Left"), right = row.getUUID("Right");
            data.relations.put(relationKey(left, right),
                    new StateRelation(left, right, relation, row.getLong("Since")));
        }
        ListTag obligationRows = root.getList("Obligations", Tag.TAG_COMPOUND);
        for (int i = 0; i < obligationRows.size(); i++) {
            CompoundTag row = obligationRows.getCompound(i);
            if (!row.hasUUID("Id") || !row.hasUUID("State")) continue;
            ObligationKind kind = parseKind(row.getString("Kind"));
            if (kind == null) continue;
            UUID debtor = row.hasUUID("Debtor") ? row.getUUID("Debtor") : null;
            UUID creditor = row.hasUUID("Creditor") ? row.getUUID("Creditor") : null;
            Delivery delivery = parseDelivery(row.getString("Delivery"));
            ObligationStatus status = parseStatus(row.getString("Status"));
            data.obligations.put(row.getUUID("Id"), new Obligation(row.getUUID("Id"),
                    row.getUUID("State"), kind, debtor, creditor, row.getLong("Copper"),
                    row.getLong("DueAt"), status == null ? ObligationStatus.OPEN : status,
                    delivery == null ? Delivery.CARAVAN : delivery));
        }
        ListTag borderRows = root.getList("Borders", Tag.TAG_COMPOUND);
        for (int i = 0; i < borderRows.size(); i++) {
            CompoundTag row = borderRows.getCompound(i);
            if (!row.hasUUID("State")) continue;
            data.borders.put(borderKey(row.getString("Dimension"), row.getInt("X"), row.getInt("Z")),
                    row.getUUID("State"));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag stateRows = new ListTag();
        for (State state : states.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", state.id());
            row.putString("Name", state.name());
            if (state.capitalTown() != null) row.putUUID("Capital", state.capitalTown());
            if (state.ruler() != null) row.putUUID("Ruler", state.ruler());
            row.putString("CoatOfArms", state.coatOfArms());
            row.putLong("FoundedAt", state.foundedAt());
            row.putLong("UpdatedAt", state.updatedAt());
            stateRows.add(row);
        }
        root.put("States", stateRows);
        ListTag officeRows = new ListTag();
        for (OfficeHolder holder : offices.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("State", holder.stateId());
            row.putString("Office", holder.office().name());
            row.putUUID("Holder", holder.holder());
            row.putLong("At", holder.appointedAt());
            officeRows.add(row);
        }
        root.put("Offices", officeRows);
        ListTag citizenRows = new ListTag();
        for (Citizen citizen : citizens.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("State", citizen.stateId());
            row.putUUID("Player", citizen.player());
            row.putLong("At", citizen.grantedAt());
            citizenRows.add(row);
        }
        root.put("Citizens", citizenRows);
        ListTag lawRows = new ListTag();
        for (LawSetting setting : laws.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("State", setting.stateId());
            row.putString("Law", setting.law().name());
            row.putString("Value", setting.value());
            row.putLong("At", setting.updatedAt());
            lawRows.add(row);
        }
        root.put("Laws", lawRows);
        ListTag relationRows = new ListTag();
        for (StateRelation relation : relations.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Left", relation.left());
            row.putUUID("Right", relation.right());
            row.putString("Relation", relation.relation().name());
            row.putLong("Since", relation.since());
            relationRows.add(row);
        }
        root.put("Relations", relationRows);
        ListTag obligationRows = new ListTag();
        for (Obligation obligation : obligations.values()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("Id", obligation.id());
            row.putUUID("State", obligation.stateId());
            row.putString("Kind", obligation.kind().name());
            if (obligation.debtor() != null) row.putUUID("Debtor", obligation.debtor());
            if (obligation.creditor() != null) row.putUUID("Creditor", obligation.creditor());
            row.putLong("Copper", obligation.copper());
            row.putLong("DueAt", obligation.dueAt());
            row.putString("Status", obligation.status().name());
            row.putString("Delivery", obligation.delivery().name());
            obligationRows.add(row);
        }
        root.put("Obligations", obligationRows);
        ListTag borderRows = new ListTag();
        for (Map.Entry<String, UUID> entry : borders.entrySet()) {
            int split = entry.getKey().indexOf('|');
            String dimension = entry.getKey().substring(0, split);
            String[] rest = entry.getKey().substring(split + 1).split("\\|");
            if (rest.length != 2) continue;
            CompoundTag row = new CompoundTag();
            row.putString("Dimension", dimension);
            try {
                row.putInt("X", Integer.parseInt(rest[0]));
                row.putInt("Z", Integer.parseInt(rest[1]));
            } catch (NumberFormatException invalid) {
                continue;
            }
            row.putUUID("State", entry.getValue());
            borderRows.add(row);
        }
        root.put("Borders", borderRows);
        root.putInt("DataVersion", DATA_VERSION);
        return root;
    }

    private static Office parseOffice(String value) {
        try {
            return Office.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }

    private static Relation parseRelation(String value) {
        try {
            return Relation.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }

    private static ObligationKind parseKind(String value) {
        try {
            return ObligationKind.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }

    private static ObligationStatus parseStatus(String value) {
        try {
            return ObligationStatus.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }

    private static Delivery parseDelivery(String value) {
        try {
            return Delivery.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }

    private static KingdomStateLaws.Law parseLaw(String value) {
        try {
            return KingdomStateLaws.Law.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return null;
        }
    }
}
