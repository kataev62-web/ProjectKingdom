package ru.projectkingdom.npc.compat;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLPaths;
import ru.projectkingdom.npc.KingdomNpcMod;
import com.mojang.logging.LogUtils;

/**
 * One resettlement system: the Kingdom.
 *
 * <p>MCA brings its own immigrants to the inn of a village: the arrival is
 * rolled at every tick of the settlement, so a tavern of two beds fills the
 * village of the owner with dozens of visitors in a minute. The Kingdom
 * settles the residents itself — one arrival per day, only with free beds,
 * only with real food — and the immigration of MCA is therefore switched off.
 *
 * <p>The birth, the marriage and the family life of MCA stay untouched: only
 * the three switches of the arrivals at the inn are closed. The settings are
 * written into the file of MCA, so they survive a restart, and they are also
 * applied to the running session, so the very first server tick is already
 * free of the arrivals of MCA.
 */
public final class KingdomMcaImmigration {
    private KingdomMcaImmigration() {}

    private static final String CONFIG_CLASS = "forge.net.conczin.mca.Config";
    /** The three arrivals of MCA at the inn of a village. */
    private static final String[] FLAGS = {
            "innSpawnsAdventurers", "innSpawnsCultists", "innSpawnsWanderingTraders" };
    private static boolean applied;

    /**
     * Closes the immigration of MCA, once per server.
     *
     * @return true when something was changed.
     */
    public static synchronized boolean applyOnce() {
        if (applied) return false;
        applied = true;
        if (!ModList.get().isLoaded("mca")) return false;
        boolean changed = silenceRuntime();
        changed |= patchFile();
        // The state is reported on every start of the server: the operator
        // sees that the arrivals of MCA are closed, even when the settings of
        // MCA were already closed by a previous run.
        LogUtils.getLogger().info("[Kingdom] The arrivals of MCA at the inns are closed: "
                + "the Kingdom settles the residents of the settlement itself"
                + (changed ? "." : " (the settings of MCA were already closed)."));
        return changed;
    }

    /** The switches of the running session of MCA. */
    static boolean silenceRuntime() {
        try {
            Class<?> config = Class.forName(CONFIG_CLASS);
            Object instance = config.getMethod("getInstance").invoke(null);
            if (instance == null) return false;
            boolean changed = false;
            for (String flag : FLAGS) {
                Field field = config.getField(flag);
                if (field.getBoolean(instance)) {
                    field.setBoolean(instance, false);
                    changed = true;
                }
            }
            return changed;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return false;
        }
    }

    /** The switches in the file of MCA, so they survive a restart. */
    static boolean patchFile() {
        File file = new File(FMLPaths.CONFIGDIR.get().toString(), "mca.json");
        if (!file.isFile()) return false;
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            String patched = patchText(text);
            if (patched.equals(text)) return false;
            Files.write(file.toPath(), patched.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception unreadable) {
            return false;
        }
    }

    /**
     * The text of the settings of MCA with the three arrivals closed.
     *
     * <p>Only the three switches of the arrivals at the inn are touched: the
     * birth, the marriage and the family life of MCA stay untouched.
     */
    static String patchText(String text) {
        if (text == null) return "";
        String patched = text;
        for (String flag : FLAGS) {
            patched = patched.replace("\"" + flag + "\": true", "\"" + flag + "\": false");
            patched = patched.replace("\"" + flag + "\":true", "\"" + flag + "\":false");
        }
        return patched;
    }
}
