package ru.projectkingdom.testutil;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/**
 * The tags of Minecraft for the tests.
 *
 * <p>A server loads the tags of the world before the game starts; a plain
 * JUnit run does not. Without the tags a plank is not a plank and a fence is
 * not a fence, so the tests of the mine would check a world that never
 * happens. The helper reads the built-in tag files of Minecraft and binds them
 * to the registries, exactly like the server does.
 */
public final class McTags {
    private McTags() {}

    private static boolean loaded;

    /** Binds the built-in tags of Minecraft to the registries. */
    public static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Map<TagKey<Block>, List<Holder<Block>>> blocks = new HashMap<>();
        blocks.put(BlockTags.PLANKS, blockHolders("/data/minecraft/tags/blocks/planks.json"));
        blocks.put(BlockTags.WOODEN_FENCES,
                blockHolders("/data/minecraft/tags/blocks/wooden_fences.json"));
        blocks.put(BlockTags.FENCES, blockHolders("/data/minecraft/tags/blocks/fences.json"));
        bind(BuiltInRegistries.BLOCK, blocks);

        Map<TagKey<Item>, List<Holder<Item>>> items = new HashMap<>();
        items.put(ItemTags.PLANKS, itemHolders("/data/minecraft/tags/items/planks.json"));
        items.put(ItemTags.WOODEN_FENCES,
                itemHolders("/data/minecraft/tags/items/wooden_fences.json"));
        bind(BuiltInRegistries.ITEM, items);
    }

    private static <T> void bind(Registry<T> registry, Map<TagKey<T>, List<Holder<T>>> tags) {
        if (!(registry instanceof MappedRegistry<T> mapped)) return;
        mapped.unfreeze();
        mapped.bindTags(tags);
        mapped.freeze();
    }

    private static List<Holder<Block>> blockHolders(String path) {
        List<Holder<Block>> holders = new ArrayList<>();
        for (String id : values(path, "blocks", new HashSet<>())) {
            var location = ResourceLocation.tryParse(id);
            if (location == null) continue;
            var key = ResourceKey.create(Registries.BLOCK, location);
            BuiltInRegistries.BLOCK.getHolder(key).ifPresent(holders::add);
        }
        return holders;
    }

    private static List<Holder<Item>> itemHolders(String path) {
        List<Holder<Item>> holders = new ArrayList<>();
        for (String id : values(path, "items", new HashSet<>())) {
            var location = ResourceLocation.tryParse(id);
            if (location == null) continue;
            var key = ResourceKey.create(Registries.ITEM, location);
            BuiltInRegistries.ITEM.getHolder(key).ifPresent(holders::add);
        }
        return holders;
    }

    /** The values of a tag file, with the references of other tags resolved. */
    private static List<String> values(String path, String kind, Set<String> seen) {
        List<String> result = new ArrayList<>();
        if (!seen.add(path)) return result;
        try (InputStream stream = McTags.class.getResourceAsStream(path)) {
            if (stream == null) return result;
            JsonObject root = JsonParser.parseReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray values = root.getAsJsonArray("values");
            if (values == null) return result;
            for (JsonElement element : values) {
                if (!element.isJsonPrimitive()) continue;
                String value = element.getAsString();
                if (value.startsWith("#")) {
                    String name = value.substring(1);
                    int split = name.indexOf(':');
                    String namespace = split < 0 ? "minecraft" : name.substring(0, split);
                    String tag = split < 0 ? name : name.substring(split + 1);
                    result.addAll(values("/data/" + namespace + "/tags/" + kind + "/" + tag + ".json",
                            kind, seen));
                } else result.add(value);
            }
        } catch (Exception unreadable) {
            // A tag that cannot be read stays empty: the test shows the truth.
        }
        return result;
    }
}
