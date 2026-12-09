package ru.projectkingdom.quest;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Один журнал на мир, ключ — UUID игрока. Только серверный поток. */
public final class AvalonQuestData extends SavedData {
    private final Map<UUID, AvalonQuestProgress> players = new HashMap<>();

    public static AvalonQuestData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                AvalonQuestData::load, AvalonQuestData::new, "kingdom_avalon_quests");
    }
    public static AvalonQuestData load(CompoundTag tag) {
        AvalonQuestData data = new AvalonQuestData();
        CompoundTag stored = tag.getCompound("players");
        for (String key : stored.getAllKeys()) {
            UUID player;
            try { player = UUID.fromString(key); }
            catch (IllegalArgumentException ignored) { continue; }
            ListTag list = stored.getList(key, Tag.TAG_STRING);
            List<String> facts = new ArrayList<>();
            for (int i = 0; i < list.size(); i++) facts.add(list.getString(i));
            data.players.put(player, new AvalonQuestProgress(facts));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag) {
        CompoundTag stored = new CompoundTag();
        players.forEach((id, progress) -> {
            ListTag facts = new ListTag();
            progress.facts().stream().sorted().forEach(event -> facts.add(StringTag.valueOf(event)));
            stored.put(id.toString(), facts);
        });
        tag.put("players", stored);
        tag.putInt("version", 1);
        return tag;
    }
    boolean record(UUID player, String event) {
        AvalonQuestProgress progress = players.get(player);
        if (progress == null) {
            progress = new AvalonQuestProgress();
            if (!progress.record(event)) return false;
            players.put(player, progress);
        } else if (!progress.record(event)) return false;
        setDirty();
        return true;
    }
    boolean has(UUID player,String event){var p=players.get(player);return p!=null&&p.facts().contains(event);}
    List<AvalonQuestProgress.Entry> snapshot(UUID player) {
        AvalonQuestProgress progress = players.get(player);
        return (progress == null ? new AvalonQuestProgress() : progress).entries();
    }
}
