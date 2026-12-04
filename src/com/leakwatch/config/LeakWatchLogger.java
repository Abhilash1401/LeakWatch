package com.leakwatch.config;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Thread-safe, pure-Java diagnostic logger that writes structured log lines
 * to both standard output and a timestamped log file inside the configured
 * output directory.
 */
public final class LeakWatchLogger implements AutoCloseable {

    /**
     * Log severity levels.
     */
    public enum Level {
        INFO,
        WARN,
        ALERT,
        ERROR
    }

    private static final DateTimeFormatter TIMESTAMP_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    private static final DateTimeFormatter FILE_STAMP_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    private final ReentrantLock lock = new ReentrantLock();
    private final Path logFilePath;
    private final BufferedWriter fileWriter;
    private volatile boolean closed = false;
    private volatile Consumer<String> uiListener;

    /**
     * Creates a logger writing to a timestamped log file in {@code outputDirectory}.
     *
     * @param outputDirectory directory where the log file will be created
     * @throws IOException if the directory or log file cannot be created
     */
    public LeakWatchLogger(Path outputDirectory) throws IOException {
        Files.createDirectories(outputDirectory);
        String stamp = FILE_STAMP_FMT.format(Instant.now());
        this.logFilePath = outputDirectory.resolve("leakwatch-" + stamp + ".log");
        this.fileWriter = Files.newBufferedWriter(
                logFilePath,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND
        );
    }

    public Path getLogFilePath() {
        return logFilePath;
    }

    public void setUiListener(Consumer<String> uiListener) {
        this.uiListener = uiListener;
    }

    public void info(String component, String message) {
        log(Level.INFO, component, message, null);
    }

    public void warn(String component, String message) {
        log(Level.WARN, component, message, null);
    }

    public void alert(String component, String message) {
        log(Level.ALERT, component, message, null);
    }

    public void error(String component, String message, Throwable error) {
        log(Level.ERROR, component, message, error);
    }

    /**
     * Writes a formatted log entry to console and log file safely.
     */
    public void log(Level level, String component, String message, Throwable error) {
        String ts = TIMESTAMP_FMT.format(Instant.now());
        String line = String.format("[%s] [%-5s] [%-18s] %s", ts, level.name(), component, message);

        lock.lock();
        try {
            if (level == Level.ERROR) {
                System.err.println(line);
                if (error != null) {
                    error.printStackTrace(System.err);
                }
            } else {
                System.out.println(line);
            }

            if (!closed && fileWriter != null) {
                fileWriter.write(line);
                fileWriter.newLine();
                if (error != null) {
                    fileWriter.write("    Exception: " + error.getClass().getName() + ": " + error.getMessage());
                    fileWriter.newLine();
                    for (StackTraceElement ste : error.getStackTrace()) {
                        fileWriter.write("        at " + ste);
                        fileWriter.newLine();
                    }
                }
                fileWriter.flush();
            }

            Consumer<String> listener = this.uiListener;
            if (listener != null) {
                listener.accept(line);
            }
        } catch (IOException ioEx) {
            System.err.println("[LeakWatchLogger] Failed writing to log file: " + ioEx.getMessage());
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (!closed) {
                closed = true;
                if (fileWriter != null) {
                    fileWriter.flush();
                    fileWriter.close();
                }
            }
        } catch (IOException e) {
            System.err.println("[LeakWatchLogger] Error closing log file: " + e.getMessage());
        } finally {
            lock.unlock();
        }
    }
}
