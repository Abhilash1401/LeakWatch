package com.leakwatch;

import com.leakwatch.agent.LeakWatchAgent;
import com.leakwatch.analyzer.RetentionAnalyzer;
import com.leakwatch.config.LeakWatchConfig;
import com.leakwatch.config.LeakWatchLogger;
import com.leakwatch.demo.LeakWatchSelfTest;
import com.leakwatch.demo.SimulatedWorkload;
import com.leakwatch.report.ReportGenerator;
import com.leakwatch.tracker.AllocationTracker;
import com.leakwatch.tracker.HeapMonitor;
import com.leakwatch.tracker.PidLeakChecker;
import com.leakwatch.ui.LeakWatchGui;

import java.util.List;
import java.util.Locale;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Main entry point for LeakWatch (Pure Java Memory Leak Detection & Analysis Tool).
 * <p>
 * Coordinates the full 5-stage workflow:
 * <ol>
 *   <li>Initialization & Configuration</li>
 *   <li>Instrumentation & Heap Allocation Tracking</li>
 *   <li>Object Lifecycle & Retention Analysis</li>
 *   <li>Leak Detection & Report/Log Generation</li>
 *   <li>Demo / Verification & Clean Shutdown</li>
 * </ol>
 */
public final class LeakWatchMain {

    private LeakWatchMain() {
    }

    public static void main(String[] args) {
        LeakWatchConfig config;
        try {
            config = LeakWatchConfig.fromArgs(args);
        } catch (IllegalArgumentException e) {
            System.err.println("Configuration error: " + e.getMessage());
            LeakWatchConfig.printHelp();
            System.exit(1);
            return;
        }

        if (config.getMode() == LeakWatchConfig.Mode.GUI) {
            LeakWatchGui.launch(config);
            return;
        }

        if (config.getMode() == LeakWatchConfig.Mode.PID) {
            runPidCheck(config);
            return;
        }

        if (config.getMode() == LeakWatchConfig.Mode.VERIFY) {
            try {
                LeakWatchSelfTest.runAll(config.getOutputDirectory());
            } catch (Throwable t) {
                System.err.println("Verification failed: " + t.getMessage());
                t.printStackTrace(System.err);
                System.exit(2);
            }
            return;
        }

        runDiagnosticSession(config);
    }

    private static void runPidCheck(LeakWatchConfig config) {
        if (config.getTargetPid().isBlank()) {
            System.out.println("Running Java Processes:");
            List<PidLeakChecker.JavaProcessInfo> procs = PidLeakChecker.listJavaProcesses();
            if (procs.isEmpty()) {
                System.out.println("  (No other Java processes found)");
            } else {
                for (PidLeakChecker.JavaProcessInfo p : procs) {
                    System.out.println("  " + p);
                }
            }
            System.out.println("Pass --pid=<PID> to check a specific Java process.");
            return;
        }

        try (LeakWatchLogger logger = new LeakWatchLogger(config.getOutputDirectory())) {
            PidLeakChecker.PidCheckResult res = PidLeakChecker.checkPid(
                    config.getTargetPid(),
                    config.getPidCheckDurationSeconds(),
                    config.getHeapUsageThresholdPercent(),
                    logger
            );
            System.out.println();
            System.out.println("================================================================================");
            System.out.println("  PID " + res.getPid() + " VERDICT: " + res.getVerdict());
            System.out.println("================================================================================");
            System.out.println("  Reason       : " + res.getReason());
            System.out.printf(Locale.US, "  Heap T1 -> T2: %.2f MB -> %.2f MB (delta %+.2f KB, %.1f KB/s)%n",
                    res.getT1HeapBytes() / (1024.0 * 1024.0),
                    res.getT2HeapBytes() / (1024.0 * 1024.0),
                    res.getHeapDeltaBytes() / 1024.0,
                    res.getGrowthRateKbPerSec());
            System.out.printf(Locale.US, "  Heap Usage   : %.1f%% (max %.2f MB)%n",
                    res.getHeapUsagePercent(), res.getMaxHeapBytes() / (1024.0 * 1024.0));
            System.out.println("  GC Cycles    : " + res.getT1GcCount() + " -> " + res.getT2GcCount());
            if (!res.getGrowingClasses().isEmpty()) {
                System.out.println("  Top Growing Classes (Post-GC):");
                for (PidLeakChecker.ClassGrowth cg : res.getGrowingClasses()) {
                    System.out.printf(Locale.US, "    * %-45s +%d instances (+%.2f KB)%n",
                            cg.getClassName(), cg.getDeltaInstances(), cg.getDeltaBytes() / 1024.0);
                }
            }
            System.out.println("================================================================================");
        } catch (Throwable t) {
            System.err.println("PID check failed: " + t.getMessage());
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void runDiagnosticSession(LeakWatchConfig config) {
        LeakWatchLogger logger = null;
        ScheduledExecutorService sampler = null;
        AtomicBoolean cleanedUp = new AtomicBoolean(false);
        SimulatedWorkload workload = null;

        try {
            logger = new LeakWatchLogger(config.getOutputDirectory());
            logger.info("LeakWatchMain", "Initializing LeakWatch...");
            logger.info("LeakWatchMain", "Config: " + config);
            logger.info("LeakWatchMain", "Java Agent Attached: " + LeakWatchAgent.isAgentAttached());
            logger.info("LeakWatchMain", "Log file: " + logger.getLogFilePath().toAbsolutePath());

            HeapMonitor heapMonitor = new HeapMonitor();
            AllocationTracker tracker = new AllocationTracker(config, logger, heapMonitor);
            RetentionAnalyzer analyzer = new RetentionAnalyzer(config, logger, tracker, heapMonitor);
            ReportGenerator reportGenerator = new ReportGenerator(config, logger);

            // Capture baseline T1 heap snapshot
            analyzer.recordSnapshot();

            // Background periodic sampler (daemon thread so it never blocks JVM exit)
            final LeakWatchLogger finalLogger = logger;
            sampler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "leakwatch-sampler");
                t.setDaemon(true);
                return t;
            });
            sampler.scheduleAtFixedRate(() -> {
                try {
                    tracker.refreshLifecycleState();
                    analyzer.recordSnapshot();
                } catch (Throwable t) {
                    finalLogger.error("Sampler", "Background sampling error ignored", t);
                }
            }, config.getSamplingIntervalMs(), config.getSamplingIntervalMs(), TimeUnit.MILLISECONDS);

            // Register JVM shutdown hook for clean resource release
            final ScheduledExecutorService finalSampler = sampler;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                if (cleanedUp.compareAndSet(false, true)) {
                    shutdownResources(finalSampler, finalLogger);
                }
            }, "leakwatch-shutdown-hook"));

            if (config.getMode() == LeakWatchConfig.Mode.DEMO) {
                workload = new SimulatedWorkload(config, logger, tracker);
                workload.run();
            } else {
                logger.info("LeakWatchMain", "MONITOR mode active. Observing JVM for 5 seconds...");
                Thread.sleep(5000L);
            }

            // Perform final cross-GC retention analysis & generate reports
            RetentionAnalyzer.AnalysisResult result = analyzer.analyze();
            if (workload != null) {
                logger.info("LeakWatchMain",
                        "Simulated workload final state: leakyCache="
                                + workload.getLeakyCacheSize()
                                + ", listeners=" + workload.getListenerRegistrySize());
            }
            reportGenerator.generate(result, tracker);

            logger.info("LeakWatchMain", "LeakWatch diagnostic session completed cleanly.");
        } catch (Throwable t) {
            if (logger != null) {
                logger.error("LeakWatchMain", "Fatal error in diagnostic session", t);
            } else {
                t.printStackTrace(System.err);
            }
            System.exit(1);
        } finally {
            if (cleanedUp.compareAndSet(false, true)) {
                shutdownResources(sampler, logger);
            }
        }
    }

    private static void shutdownResources(ScheduledExecutorService sampler, LeakWatchLogger logger) {
        if (sampler != null && !sampler.isShutdown()) {
            sampler.shutdownNow();
            try {
                sampler.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (logger != null) {
            logger.info("LeakWatchMain", "Shutting down LeakWatch resources.");
            logger.close();
        }
    }
}
