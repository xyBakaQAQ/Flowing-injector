package com.xybakaqaq.flowing.utils.system;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;

/** JDK-only logger shared by the agent and client, independent of Minecraft's logging pipeline. */
public final class FileLogger {
    public static final FileLogger INSTANCE = new FileLogger();

    private FileLogger() {}

    /** Only the attach entry resets the file; private client logger copies keep appending. */
    public synchronized void startSession() {
        try {
            Path path = logPath();
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(path, "", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (Exception ignored) {
            // Logging must never fall back to Minecraft's console, including reset failures.
        }
    }

    public void info(String message, Object... arguments) {
        write("INFO", message, arguments);
    }

    public void warn(String message, Object... arguments) {
        write("WARN", message, arguments);
    }

    public void error(String message, Object... arguments) {
        write("ERROR", message, arguments);
    }

    private synchronized void write(String level, String message, Object[] arguments) {
        try {
            Throwable failure = arguments.length > 0 && arguments[arguments.length - 1] instanceof Throwable t ? t : null;
            int argumentCount = arguments.length - (failure != null ? 1 : 0);
            StringBuilder formatted = new StringBuilder();
            int offset = 0;
            for (int i = 0; i < argumentCount; i++) {
                int placeholder = message.indexOf("{}", offset);
                if (placeholder < 0) break;
                formatted.append(message, offset, placeholder).append(arguments[i]);
                offset = placeholder + 2;
            }
            formatted.append(message, offset, message.length());
            StringWriter output = new StringWriter();
            PrintWriter writer = new PrintWriter(output);
            writer.println("[flowing-agent] " + Instant.now() + " [" + level + "] " + formatted);
            if (failure != null) failure.printStackTrace(writer);
            writer.flush();
            Path path = logPath();
            Path parent = path.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(path, output.toString(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
            // Never fall back to the game's console/logs, even if the file is unwritable.
        }
    }

    private static Path logPath() {
        String override = System.getProperty("flowing.log.path");
        return override == null || override.isBlank() ? ClientFiles.log() : Path.of(override);
    }
}
