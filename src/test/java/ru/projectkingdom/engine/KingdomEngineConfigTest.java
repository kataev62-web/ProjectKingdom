package ru.projectkingdom.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.Test;

final class KingdomEngineConfigTest {

    @Test void defaultsKeepTheBridgeDisabled() {
        KingdomEngineConfig config = KingdomEngineConfig.defaults();
        assertFalse(config.enabled(), "the bridge must stay off until the operator enables it");
        assertEquals("127.0.0.1", config.host());
        assertEquals(50051, config.port());
    }

    @Test void propertiesAreRead() {
        Properties properties = new Properties();
        properties.setProperty("engine.enabled", "true");
        properties.setProperty("engine.host", "10.0.0.5");
        properties.setProperty("engine.port", "50100");
        properties.setProperty("engine.observeIntervalTicks", "40");
        properties.setProperty("engine.planIntervalTicks", "20");
        properties.setProperty("engine.requestTimeoutMillis", "1500");
        KingdomEngineConfig config = KingdomEngineConfig.from(properties);
        assertTrue(config.enabled());
        assertEquals("10.0.0.5", config.host());
        assertEquals(50100, config.port());
        assertEquals(40, config.observeIntervalTicks());
        assertEquals(20, config.planIntervalTicks());
        assertEquals(1500, config.requestTimeoutMillis());
    }

    @Test void brokenValuesFallBackToSafeDefaults() {
        Properties properties = new Properties();
        properties.setProperty("engine.port", "not-a-number");
        properties.setProperty("engine.observeIntervalTicks", "1");
        properties.setProperty("engine.planIntervalTicks", "0");
        KingdomEngineConfig config = KingdomEngineConfig.from(properties);
        assertEquals(50051, config.port());
        assertTrue(config.observeIntervalTicks() >= 20, "the observation interval must stay reasonable");
        assertTrue(config.planIntervalTicks() >= 10, "the plan interval must stay reasonable");
    }

    @Test void missingFileKeepsTheDefaults() throws IOException {
        Path directory = Files.createTempDirectory("kingdom-engine-config");
        KingdomEngineConfig config = KingdomEngineConfig.load(directory);
        assertFalse(config.enabled());
        assertEquals(50051, config.port());
    }
}
