package ru.capri.server;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/** Loads the local lab mode from config/capri-lab.properties. */
public final class CapriLabConfig {
    public enum Mode {
        SECURE,
        UNSAFE_LOCAL
    }

    private static volatile boolean enabled = true;
    private static volatile Mode mode = Mode.SECURE;

    private CapriLabConfig() {
    }

    public static void load() {
        Path configPath = FabricLoader.getInstance()
                .getConfigDir()
                .resolve("capri-lab.properties");

        Properties properties = new Properties();
        try {
            Files.createDirectories(configPath.getParent());

            if (Files.notExists(configPath)) {
                properties.setProperty("enabled", "true");
                properties.setProperty("mode", "secure");
                try (Writer writer = Files.newBufferedWriter(configPath)) {
                    properties.store(writer,
                            "CapriLab settings. unsafe_local is restricted to local loopback/single-player testing.");
                }
            }

            try (Reader reader = Files.newBufferedReader(configPath)) {
                properties.load(reader);
            }

            enabled = Boolean.parseBoolean(properties.getProperty("enabled", "true"));
            String rawMode = properties.getProperty("mode", "secure")
                    .trim().toLowerCase(Locale.ROOT);
            mode = rawMode.equals("unsafe_local") ? Mode.UNSAFE_LOCAL : Mode.SECURE;

            System.out.println("[CapriLab] enabled=" + enabled + ", mode=" + mode
                    + ", config=" + configPath.toAbsolutePath());
        } catch (IOException exception) {
            enabled = false;
            mode = Mode.SECURE;
            System.err.println("[CapriLab] Could not load config; lab actions disabled.");
            exception.printStackTrace();
        }
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static Mode getMode() {
        return mode;
    }
}
