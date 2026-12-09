package ru.projectkingdom.life;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Durable player life, death-site, family nomination, and estate receipts. */
public final class KingdomLifeData extends SavedData {
    private static final String KEY = "kingdom_life_v1";
    public static final long YEAR_TICKS = 24_000L * 30L;
    public static final long SPIRIT_RETURN_TICKS = 24_000L * 3L;
    public enum State { ALIVE, GHOST, SPIRIT, ARCHIVED }
    public record Person(UUID id, long bornAt, State state, String deathDimension, long deathPos,
                         long diedAt, long spiritReturnsAt, UUID nominatedHeir,
                         boolean estateClaimed, boolean battleDeath, String officialBattleId) {}
    private final Map<UUID, Person> people = new LinkedHashMap<>();
    private final Map<UUID, String> activeBattles = new LinkedHashMap<>();
    private final Map<String, Boolean> completedBattles = new LinkedHashMap<>();

    public static KingdomLifeData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(KingdomLifeData::load,
                KingdomLifeData::new, KEY);
    }
    public Person person(UUID id, long now) {
        if (id == null) return null;
        Person existing = people.get(id);
        if (existing != null) return existing;
        Person created = new Person(id, Math.max(0, now), State.ALIVE, "", 0, 0, 0, null, false, false, "");
        people.put(id, created); setDirty(); return created;
    }
    public Person find(UUID id) { return people.get(id); }
    public int age(UUID id, long now) {
        Person person = person(id, now);
        long years = Math.max(0, now - person.bornAt()) / YEAR_TICKS;
        return (int) Math.min(120, 18 + years);
    }
    public boolean nominateHeir(UUID owner, UUID heir, long now) {
        if (owner == null || heir == null || owner.equals(heir)) return false;
        Person person = person(owner, now);
        if (person.state() != State.ALIVE) return false;
        people.put(owner, copy(person, person.state(), person.deathDimension(), person.deathPos(),
                person.diedAt(), person.spiritReturnsAt(), heir, person.estateClaimed(), person.battleDeath()));
        setDirty(); return true;
    }
    public boolean recordDeath(UUID id, String dimension, long packedPos, long now, boolean battle) {
        if (id == null || dimension == null || dimension.isBlank()) return false;
        Person person = person(id, now);
        if (person.state() != State.ALIVE) return false;
        String battleId = activeBattles.remove(id);
        people.put(id, copy(person, State.GHOST, dimension, packedPos, now, 0,
                person.nominatedHeir(), false, battle || battleId != null, battleId));
        setDirty(); return true;
    }
    /** Recruits/Siegeworks adapters mark verified participants before lethal battle damage. */
    public boolean beginOfficialBattle(UUID player, String battleId) {
        if (player == null || battleId == null || battleId.isBlank() || battleId.length() > 80) return false;
        activeBattles.put(player, battleId); setDirty(); return true;
    }
    public void completeOfficialBattle(String battleId) {
        if (battleId == null || battleId.isBlank()) return;
        completedBattles.put(battleId, true); setDirty();
    }
    public boolean battleComplete(String battleId) { return battleId != null && completedBattles.getOrDefault(battleId, false); }
    public boolean beginSpiritReturn(UUID id, long now) {
        Person person = people.get(id);
        if (person == null || person.state() != State.GHOST || now > Long.MAX_VALUE - SPIRIT_RETURN_TICKS) return false;
        people.put(id, copy(person, State.SPIRIT, person.deathDimension(), person.deathPos(),
                person.diedAt(), now + SPIRIT_RETURN_TICKS, person.nominatedHeir(),
                person.estateClaimed(), person.battleDeath()));
        setDirty(); return true;
    }
    public boolean canReturn(UUID id, long now) {
        Person person = people.get(id);
        return person != null && person.state() == State.SPIRIT && now >= person.spiritReturnsAt();
    }
    public boolean revive(UUID id, long now) {
        Person person = people.get(id);
        if (person == null || person.state() == State.ALIVE || person.state() == State.ARCHIVED) return false;
        people.put(id, copy(person, State.ALIVE, "", 0, 0, 0,
                person.nominatedHeir(), person.estateClaimed(), false, ""));
        setDirty(); return true;
    }
    public boolean canClaim(UUID deceased, UUID heir) {
        Person person = people.get(deceased);
        return person != null && person.state() == State.GHOST && !person.estateClaimed()
                && heir != null && heir.equals(person.nominatedHeir());
    }
    public boolean markEstateClaimed(UUID deceased, UUID heir) {
        if (!canClaim(deceased, heir)) return false;
        Person person = people.get(deceased);
        people.put(deceased, copy(person, State.ARCHIVED, person.deathDimension(), person.deathPos(),
                person.diedAt(), person.spiritReturnsAt(), person.nominatedHeir(), true, person.battleDeath()));
        setDirty(); return true;
    }
    public static KingdomLifeData load(CompoundTag root) {
        KingdomLifeData data = new KingdomLifeData();
        for (Tag tag : root.getList("People", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) tag;
            if (!row.hasUUID("Id")) continue;
            try {
                UUID id = row.getUUID("Id");
                State state = State.valueOf(row.getString("State"));
                data.people.put(id, new Person(id, Math.max(0, row.getLong("BornAt")), state,
                        row.getString("DeathDimension"), row.getLong("DeathPos"), Math.max(0, row.getLong("DiedAt")),
                        Math.max(0, row.getLong("SpiritReturnsAt")), row.hasUUID("Heir") ? row.getUUID("Heir") : null,
                        row.getBoolean("EstateClaimed"), row.getBoolean("BattleDeath"), row.getString("BattleId")));
            } catch (IllegalArgumentException ignored) { }
        }
        for (Tag tag : root.getList("ActiveBattles", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) tag;
            if (row.hasUUID("Player") && !row.getString("Battle").isBlank()) data.activeBattles.put(row.getUUID("Player"), row.getString("Battle"));
        }
        for (Tag tag : root.getList("CompletedBattles", Tag.TAG_COMPOUND)) {
            CompoundTag row = (CompoundTag) tag;
            if (!row.getString("Battle").isBlank()) data.completedBattles.put(row.getString("Battle"), true);
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag root) {
        ListTag list = new ListTag();
        for (Person person : people.values()) {
            CompoundTag row = new CompoundTag(); row.putUUID("Id", person.id()); row.putLong("BornAt", person.bornAt());
            row.putString("State", person.state().name()); row.putString("DeathDimension", person.deathDimension());
            row.putLong("DeathPos", person.deathPos()); row.putLong("DiedAt", person.diedAt());
            row.putLong("SpiritReturnsAt", person.spiritReturnsAt());
            if (person.nominatedHeir() != null) row.putUUID("Heir", person.nominatedHeir());
            row.putBoolean("EstateClaimed", person.estateClaimed()); row.putBoolean("BattleDeath", person.battleDeath());
            row.putString("BattleId", person.officialBattleId());
            list.add(row);
        }
        root.put("People", list);
        ListTag battles = new ListTag();
        activeBattles.forEach((player, battle) -> { CompoundTag row=new CompoundTag(); row.putUUID("Player",player); row.putString("Battle",battle); battles.add(row); });
        root.put("ActiveBattles", battles);
        ListTag completed = new ListTag();
        completedBattles.keySet().forEach(battle -> { CompoundTag row=new CompoundTag(); row.putString("Battle",battle); completed.add(row); });
        root.put("CompletedBattles", completed);
        return root;
    }
    private static Person copy(Person person, State state, String dimension, long pos, long diedAt,
                              long returnAt, UUID heir, boolean claimed, boolean battle) {
        return copy(person, state, dimension, pos, diedAt, returnAt, heir, claimed, battle, person.officialBattleId());
    }
    private static Person copy(Person person, State state, String dimension, long pos, long diedAt,
                              long returnAt, UUID heir, boolean claimed, boolean battle, String battleId) {
        return new Person(person.id(), person.bornAt(), state, dimension, pos, diedAt, returnAt, heir, claimed, battle, battleId == null ? "" : battleId);
    }
}
