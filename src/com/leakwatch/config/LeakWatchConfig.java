package com.leakwatch.config;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

/**
 * Configuration for the LeakWatch memory leak detection and analysis tool.
 * <p>
 * Holds all tunable parameters including sampling interval, object age/retention
 * thresholds, GC survival thresholds, heap/allocation thresholds, output directory,
 * and execution mode. Validates all parameters on construction.
 */
public final class LeakWatchConfig {

    /**
     * Execution mode for LeakWatch.
     */
    public enum Mode {
        /** Runs the built-in simulated workload demonstrating normal and leaking patterns. */
        DEMO,
        /** Launches the pure-Java Swing GUI dashboard. */
        GUI,
        /** Attaches to an external running Java PID and checks whether it is LEAKING or SAFE. */
        PID,
        /** Runs the built-in pure Java self-test verification suite. */
        VERIFY,
        /** Starts passive monitoring (suitable when attached via agent or embedded). */
        MONITOR
    }

    private final long samplingIntervalMs;
    private final long objectAgeThresholdMs;
    private final int gcSurvivalThreshold;
    private final double heapUsageThresholdPercent;
    private final long allocationThresholdBytes;
    private final int suspectInstanceThreshold;
    private final int maxStackDepth;
    private final Path outputDirectory;
    private final Mode mode;
    private final String targetWorkloadName;
    private final boolean triggerGcOnAnalysis;
    private final int demoCycles;
    private final String targetPid;
    private final int pidCheckDurationSeconds;

    private LeakWatchConfig(Builder builder) {
        this.samplingIntervalMs = builder.samplingIntervalMs;
        this.objectAgeThresholdMs = builder.objectAgeThresholdMs;
        this.gcSurvivalThreshold = builder.gcSurvivalThreshold;
        this.heapUsageThresholdPercent = builder.heapUsageThresholdPercent;
        this.allocationThresholdBytes = builder.allocationThresholdBytes;
        this.suspectInstanceThreshold = builder.suspectInstanceThreshold;
        this.maxStackDepth = builder.maxStackDepth;
        this.outputDirectory = builder.outputDirectory;
        this.mode = builder.mode;
        this.targetWorkloadName = builder.targetWorkloadName;
        this.triggerGcOnAnalysis = builder.triggerGcOnAnalysis;
        this.demoCycles = builder.demoCycles;
        this.targetPid = builder.targetPid;
        this.pidCheckDurationSeconds = builder.pidCheckDurationSeconds;
        validate();
    }

    /**
     * Validates all configuration parameters and throws {@link IllegalArgumentException}
     * if any parameter is out of range.
     */
    public void validate() {
        if (samplingIntervalMs < 50) {
            throw new IllegalArgumentException(
                    "samplingIntervalMs must be >= 50 ms, got: " + samplingIntervalMs);
        }
        if (objectAgeThresholdMs < 0) {
            throw new IllegalArgumentException(
                    "objectAgeThresholdMs must be >= 0 ms, got: " + objectAgeThresholdMs);
        }
        if (gcSurvivalThreshold < 1) {
            throw new IllegalArgumentException(
                    "gcSurvivalThreshold must be >= 1, got: " + gcSurvivalThreshold);
        }
        if (heapUsageThresholdPercent <= 0.0 || heapUsageThresholdPercent > 100.0) {
            throw new IllegalArgumentException(
                    "heapUsageThresholdPercent must be in (0, 100], got: " + heapUsageThresholdPercent);
        }
        if (allocationThresholdBytes < 1024) {
            throw new IllegalArgumentException(
                    "allocationThresholdBytes must be >= 1024 bytes, got: " + allocationThresholdBytes);
        }
        if (suspectInstanceThreshold < 1) {
            throw new IllegalArgumentException(
                    "suspectInstanceThreshold must be >= 1, got: " + suspectInstanceThreshold);
        }
        if (maxStackDepth < 1 || maxStackDepth > 64) {
            throw new IllegalArgumentException(
                    "maxStackDepth must be between 1 and 64, got: " + maxStackDepth);
        }
        if (outputDirectory == null) {
            throw new IllegalArgumentException("outputDirectory must not be null");
        }
        if (mode == null) {
            throw new IllegalArgumentException("mode must not be null");
        }
        if (targetWorkloadName == null || targetWorkloadName.isBlank()) {
            throw new IllegalArgumentException("targetWorkloadName must not be blank");
        }
        if (demoCycles < 1) {
            throw new IllegalArgumentException("demoCycles must be >= 1, got: " + demoCycles);
        }
    }

    /**
     * Parses command-line arguments into a {@link LeakWatchConfig}.
     *
     * @param args CLI arguments
     * @return validated {@link LeakWatchConfig}
     */
    public static LeakWatchConfig fromArgs(String[] args) {
        Builder builder = new Builder();
        if (args == null || args.length == 0) {
            // Double-clicking LeakWatch.jar (no CLI args) launches the GUI directly
            builder.mode(Mode.GUI);
            return builder.build();
        }
        for (String arg : args) {
            if (arg == null || arg.isBlank()) {
                continue;
            }
            if ("--help".equals(arg) || "-h".equals(arg)) {
                printHelpAndExit();
            }
            if (!arg.startsWith("--") || !arg.contains("=")) {
                throw new IllegalArgumentException(
                        "Invalid argument format (expected --key=value): " + arg);
            }
            int eq = arg.indexOf('=');
            String key = arg.substring(2, eq).trim().toLowerCase();
            String value = arg.substring(eq + 1).trim();

            switch (key) {
                case "interval":
                    builder.samplingIntervalMs(parseLong(key, value));
                    break;
                case "age-threshold":
                    builder.objectAgeThresholdMs(parseLong(key, value));
                    break;
                case "gc-threshold":
                    builder.gcSurvivalThreshold(parseInt(key, value));
                    break;
                case "heap-threshold":
                    builder.heapUsageThresholdPercent(parseDouble(key, value));
                    break;
                case "alloc-threshold-mb":
                    builder.allocationThresholdBytes(parseLong(key, value) * 1024L * 1024L);
                    break;
                case "suspect-instances":
                    builder.suspectInstanceThreshold(parseInt(key, value));
                    break;
                case "stack-depth":
                    builder.maxStackDepth(parseInt(key, value));
                    break;
                case "output":
                    try {
                        builder.outputDirectory(Paths.get(value));
                    } catch (InvalidPathException e) {
                        throw new IllegalArgumentException("Invalid output path: " + value, e);
                    }
                    break;
                case "mode":
                    try {
                        builder.mode(Mode.valueOf(value.toUpperCase()));
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException(
                                "Invalid mode '" + value + "'. Expected: DEMO, GUI, VERIFY, MONITOR");
                    }
                    break;
                case "target":
                    builder.targetWorkloadName(value);
                    break;
                case "trigger-gc":
                    builder.triggerGcOnAnalysis(Boolean.parseBoolean(value));
                    break;
                case "demo-cycles":
                    builder.demoCycles(parseInt(key, value));
                    break;
                case "pid":
                    builder.targetPid(value);
                    builder.mode(Mode.PID);
                    break;
                case "pid-duration":
                    builder.pidCheckDurationSeconds(parseInt(key, value));
                    break;
                default:
                    throw new IllegalArgumentException("Unknown configuration option: --" + key);
            }
        }
        return builder.build();
    }

    private static long parseLong(String key, String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid integer for --" + key + ": " + value, e);
        }
    }

    private static int parseInt(String key, String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid integer for --" + key + ": " + value, e);
        }
    }

    private static double parseDouble(String key, String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid number for --" + key + ": " + value, e);
        }
    }

    public static void printHelp() {
        System.out.println("LeakWatch - Pure Java Memory Leak Detection & Analysis Tool");
        System.out.println("Usage: java com.leakwatch.LeakWatchMain [options]");
        System.out.println("Options:");
        System.out.println("  --mode=<DEMO|GUI|PID|VERIFY|MONITOR> Execution mode (default: GUI when no args)");
        System.out.println("  --pid=<PID>                    Attach to running Java PID & check LEAKING/SAFE");
        System.out.println("  --pid-duration=<sec>           PID observation duration in seconds (default: 5)");
        System.out.println("  --interval=<ms>                Sampling interval in ms (default: 400)");
        System.out.println("  --age-threshold=<ms>           Object age threshold in ms (default: 800)");
        System.out.println("  --gc-threshold=<count>         GC cycles survived threshold (default: 2)");
        System.out.println("  --heap-threshold=<percent>     Heap usage warning threshold % (default: 70.0)");
        System.out.println("  --alloc-threshold-mb=<MB>      Allocation volume threshold in MB (default: 4)");
        System.out.println("  --suspect-instances=<count>    Min surviving instances to flag (default: 10)");
        System.out.println("  --stack-depth=<frames>         Max stack frames per allocation (default: 12)");
        System.out.println("  --output=<path>                Log and report output directory (default: leakwatch-reports)");
        System.out.println("  --target=<name>                Target workload label (default: SimulatedWorkload)");
        System.out.println("  --trigger-gc=<true|false>      Trigger diagnostic GC during analysis (default: true)");
        System.out.println("  --demo-cycles=<count>          Number of simulation cycles in DEMO mode (default: 8)");
        System.out.println("  --help, -h                     Show this help message");
    }

    private static void printHelpAndExit() {
        printHelp();
        System.exit(0);
    }

    public long getSamplingIntervalMs() {
        return samplingIntervalMs;
    }

    public long getObjectAgeThresholdMs() {
        return objectAgeThresholdMs;
    }

    public int getGcSurvivalThreshold() {
        return gcSurvivalThreshold;
    }

    public double getHeapUsageThresholdPercent() {
        return heapUsageThresholdPercent;
    }

    public long getAllocationThresholdBytes() {
        return allocationThresholdBytes;
    }

    public int getSuspectInstanceThreshold() {
        return suspectInstanceThreshold;
    }

    public int getMaxStackDepth() {
        return maxStackDepth;
    }

    public Path getOutputDirectory() {
        return outputDirectory;
    }

    public Mode getMode() {
        return mode;
    }

    public String getTargetWorkloadName() {
        return targetWorkloadName;
    }

    public boolean isTriggerGcOnAnalysis() {
        return triggerGcOnAnalysis;
    }

    public int getDemoCycles() {
        return demoCycles;
    }

    public String getTargetPid() {
        return targetPid;
    }

    public int getPidCheckDurationSeconds() {
        return pidCheckDurationSeconds;
    }

    @Override
    public String toString() {
        return "LeakWatchConfig{" +
                "mode=" + mode +
                ", samplingIntervalMs=" + samplingIntervalMs +
                ", objectAgeThresholdMs=" + objectAgeThresholdMs +
                ", gcSurvivalThreshold=" + gcSurvivalThreshold +
                ", heapUsageThresholdPercent=" + heapUsageThresholdPercent +
                ", allocationThresholdBytes=" + allocationThresholdBytes +
                ", suspectInstanceThreshold=" + suspectInstanceThreshold +
                ", maxStackDepth=" + maxStackDepth +
                ", outputDirectory=" + outputDirectory +
                ", targetWorkloadName='" + targetWorkloadName + '\'' +
                ", triggerGcOnAnalysis=" + triggerGcOnAnalysis +
                ", demoCycles=" + demoCycles +
                '}';
    }

    /**
     * Fluent builder for {@link LeakWatchConfig}.
     */
    public static final class Builder {
        private long samplingIntervalMs = 400L;
        private long objectAgeThresholdMs = 800L;
        private int gcSurvivalThreshold = 2;
        private double heapUsageThresholdPercent = 70.0;
        private long allocationThresholdBytes = 4L * 1024L * 1024L;
        private int suspectInstanceThreshold = 10;
        private int maxStackDepth = 12;
        private Path outputDirectory = Paths.get("leakwatch-reports");
        private Mode mode = Mode.DEMO;
        private String targetWorkloadName = "SimulatedWorkload";
        private boolean triggerGcOnAnalysis = true;
        private int demoCycles = 8;
        private String targetPid = "";
        private int pidCheckDurationSeconds = 5;

        public Builder samplingIntervalMs(long samplingIntervalMs) {
            this.samplingIntervalMs = samplingIntervalMs;
            return this;
        }

        public Builder objectAgeThresholdMs(long objectAgeThresholdMs) {
            this.objectAgeThresholdMs = objectAgeThresholdMs;
            return this;
        }

        public Builder gcSurvivalThreshold(int gcSurvivalThreshold) {
            this.gcSurvivalThreshold = gcSurvivalThreshold;
            return this;
        }

        public Builder heapUsageThresholdPercent(double heapUsageThresholdPercent) {
            this.heapUsageThresholdPercent = heapUsageThresholdPercent;
            return this;
        }

        public Builder allocationThresholdBytes(long allocationThresholdBytes) {
            this.allocationThresholdBytes = allocationThresholdBytes;
            return this;
        }

        public Builder suspectInstanceThreshold(int suspectInstanceThreshold) {
            this.suspectInstanceThreshold = suspectInstanceThreshold;
            return this;
        }

        public Builder maxStackDepth(int maxStackDepth) {
            this.maxStackDepth = maxStackDepth;
            return this;
        }

        public Builder outputDirectory(Path outputDirectory) {
            this.outputDirectory = Objects.requireNonNull(outputDirectory, "outputDirectory");
            return this;
        }

        public Builder mode(Mode mode) {
            this.mode = Objects.requireNonNull(mode, "mode");
            return this;
        }

        public Builder targetWorkloadName(String targetWorkloadName) {
            this.targetWorkloadName = targetWorkloadName;
            return this;
        }

        public Builder triggerGcOnAnalysis(boolean triggerGcOnAnalysis) {
            this.triggerGcOnAnalysis = triggerGcOnAnalysis;
            return this;
        }

        public Builder demoCycles(int demoCycles) {
            this.demoCycles = demoCycles;
            return this;
        }

        public Builder targetPid(String targetPid) {
            this.targetPid = targetPid != null ? targetPid : "";
            return this;
        }

        public Builder pidCheckDurationSeconds(int pidCheckDurationSeconds) {
            this.pidCheckDurationSeconds = Math.max(2, pidCheckDurationSeconds);
            return this;
        }

        public LeakWatchConfig build() {
            return new LeakWatchConfig(this);
        }
    }
}
