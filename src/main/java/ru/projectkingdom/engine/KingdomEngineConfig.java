package ru.projectkingdom.engine;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Configuration of the Kingdom Engine bridge.
 *
 * <p>The file is read from {@code config/kingdom-engine.properties}. Missing keys fall back to
 * safe defaults, and a broken file disables the bridge instead of breaking the server.</p>
 */
public final class KingdomEngineConfig {

    public static final String FILE_NAME = "kingdom-engine.properties";

    private final boolean enabled;
    private final String host;
    private final int port;
    private final int observeIntervalTicks;
    private final int planIntervalTicks;
    private final int requestTimeoutMillis;

    private KingdomEngineConfig(boolean enabled, String host, int port, int observeIntervalTicks,
                                int planIntervalTicks, int requestTimeoutMillis) {
        this.enabled = enabled;
        this.host = host;
        this.port = port;
        this.observeIntervalTicks = observeIntervalTicks;
        this.planIntervalTicks = planIntervalTicks;
        this.requestTimeoutMillis = requestTimeoutMillis;
    }

    public boolean enabled() {
        return enabled;
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public int observeIntervalTicks() {
        return observeIntervalTicks;
    }

    public int planIntervalTicks() {
        return planIntervalTicks;
    }

    public int requestTimeoutMillis() {
        return requestTimeoutMillis;
    }

    /** Default configuration: the bridge is disabled until the operator enables it. */
    public static KingdomEngineConfig defaults() {
        return new KingdomEngineConfig(false, "127.0.0.1", 50051, 100, 50, 5000);
    }

    /** Reads the configuration of the given server folder. */
    public static KingdomEngineConfig load(Path configDirectory) {
        Path file = configDirectory.resolve(FILE_NAME);
        if (!Files.exists(file)) {
            return defaults();
        }
        Properties properties = new Properties();
        try (InputStream stream = Files.newInputStream(file)) {
            properties.load(stream);
        } catch (IOException error) {
            return defaults();
        }
        return from(properties);
    }

    /** Builds the configuration from already loaded properties. */
    public static KingdomEngineConfig from(Properties properties) {
        KingdomEngineConfig fallback = defaults();
        return new KingdomEngineConfig(
                readBoolean(properties, "engine.enabled", fallback.enabled),
                readString(properties, "engine.host", fallback.host),
                readInt(properties, "engine.port", fallback.port),
                Math.max(20, readInt(properties, "engine.observeIntervalTicks", fallback.observeIntervalTicks)),
                Math.max(10, readInt(properties, "engine.planIntervalTicks", fallback.planIntervalTicks)),
                Math.max(500, readInt(properties, "engine.requestTimeoutMillis", fallback.requestTimeoutMillis)));
    }

    private static boolean readBoolean(Properties properties, String key, boolean fallback) {
        String value = properties.getProperty(key);
        if (value == null) {
            return fallback;
        }
        value = value.trim();
        return "true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value);
    }

    private static int readInt(Properties properties, String key, int fallback) {
        String value = properties.getProperty(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException error) {
            return fallback;
        }
    }

    private static String readString(Properties properties, String key, String fallback) {
        String value = properties.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            return fallback;
        }
        return value.trim();
    }
}
