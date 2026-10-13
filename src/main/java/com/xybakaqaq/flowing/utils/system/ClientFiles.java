package com.xybakaqaq.flowing.utils.system;

import java.nio.file.Path;

/** Shared storage paths for the JDK agent and the game client. */
public final class ClientFiles {
    private static final Path DIRECTORY = resolveDirectory();

    private ClientFiles() {
    }

    public static Path directory() {
        return DIRECTORY;
    }

    public static Path config() {
        return DIRECTORY.resolve("config.json");
    }

    public static Path profiles() {
        return DIRECTORY.resolve("configs");
    }

    public static Path defaultProfile() {
        return DIRECTORY.resolve("default.txt");
    }

    public static Path log() {
        return DIRECTORY.resolve("flowing-agent.log");
    }

    private static Path resolveDirectory() {
        String appData = System.getenv("APPDATA");
        Path roaming = appData != null && !appData.isBlank()
                ? Path.of(appData)
                : Path.of(System.getProperty("user.home"), "AppData", "Roaming");
        return roaming.resolve("Flowing").toAbsolutePath().normalize();
    }
}
