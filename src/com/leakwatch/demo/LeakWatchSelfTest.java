package com.leakwatch.demo;

import com.leakwatch.analyzer.LeakSuspect;
import com.leakwatch.analyzer.RetentionAnalyzer;
import com.leakwatch.config.LeakWatchConfig;
import com.leakwatch.config.LeakWatchLogger;
import com.leakwatch.database.MySqlConnectionConfig;
import com.leakwatch.report.ReportGenerator;
import com.leakwatch.tracker.AllocationTracker;
import com.leakwatch.tracker.HeapMonitor;
import com.leakwatch.tracker.TrackedObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java self-test and verification suite for LeakWatch.
 * <p>
 * Verifies:
 * <ul>
 *   <li>Configuration validation (rejecting invalid parameters)</li>
 *   <li>Non-leaking WeakReference / PhantomReference GC reclamation of short-lived objects</li>
 *   <li>Detection of retained objects across GC cycles as {@link LeakSuspect}s</li>
 *   <li>Generation of non-empty {@code .txt} and {@code .json} diagnostic reports</li>
 * </ul>
 */
public final class LeakWatchSelfTest {

    private LeakWatchSelfTest() {
    }

    /**
     * Runs all verification checks and throws {@link AssertionError} if any check fails.
     *
     * @param outputDir directory for test artifacts
     */
    public static void runAll(Path outputDir) throws Exception {
        System.out.println("=== LeakWatch Pure Java Self-Test Suite ===");

        testConfigValidation();
        testDatabaseConfigValidation();
        testGcReclamationAndLeakDetection(outputDir);

        System.out.println("=== ALL LEAKWATCH SELF-TESTS PASSED ===");
    }

    private static void testConfigValidation() {
        boolean rejectedInvalidInterval = false;
        try {
            new LeakWatchConfig.Builder().samplingIntervalMs(10).build();
        } catch (IllegalArgumentException expected) {
            rejectedInvalidInterval = true;
        }
        assertTrue(rejectedInvalidInterval, "Config must reject samplingIntervalMs < 50");

        boolean rejectedInvalidHeap = false;
        try {
            new LeakWatchConfig.Builder().heapUsageThresholdPercent(150.0).build();
        } catch (IllegalArgumentException expected) {
            rejectedInvalidHeap = true;
        }
        assertTrue(rejectedInvalidHeap, "Config must reject heapUsageThresholdPercent > 100");

        System.out.println("[PASS] testConfigValidation");
    }

    private static void testDatabaseConfigValidation() {
        MySqlConnectionConfig valid = new MySqlConnectionConfig(
                "localhost", 3306, "leakwatch", "leakwatch_user", "do-not-log-this", true);
        assertTrue(!valid.toString().contains("do-not-log-this"),
                "Database connection settings must not expose the password");

        boolean rejectedInvalidPort = false;
        try {
            new MySqlConnectionConfig("localhost", 65536, "leakwatch", "user", "", true);
        } catch (IllegalArgumentException expected) {
            rejectedInvalidPort = true;
        }
        assertTrue(rejectedInvalidPort, "Database connection config must reject invalid ports");

        boolean rejectedInvalidDatabase = false;
        try {
            new MySqlConnectionConfig("localhost", 3306, "bad-name;", "user", "", true);
        } catch (IllegalArgumentException expected) {
            rejectedInvalidDatabase = true;
        }
        assertTrue(rejectedInvalidDatabase, "Database names must reject SQL identifier characters");

        System.out.println("[PASS] testDatabaseConfigValidation");
    }

    private static void testGcReclamationAndLeakDetection(Path outputDir) throws Exception {
        LeakWatchConfig config = new LeakWatchConfig.Builder()
                .mode(LeakWatchConfig.Mode.VERIFY)
                .outputDirectory(outputDir)
                .samplingIntervalMs(100)
                .objectAgeThresholdMs(150)
                .gcSurvivalThreshold(1)
                .suspectInstanceThreshold(5)
                .triggerGcOnAnalysis(true)
                .targetWorkloadName("SelfTestWorkload")
                .build();

        try (LeakWatchLogger logger = new LeakWatchLogger(config.getOutputDirectory())) {
            HeapMonitor heapMonitor = new HeapMonitor();
            AllocationTracker tracker = new AllocationTracker(config, logger, heapMonitor);
            RetentionAnalyzer analyzer = new RetentionAnalyzer(config, logger, tracker, heapMonitor);
            analyzer.recordSnapshot();

            // Allocate short-lived objects in a helper scope
            List<TrackedObject> ephemeralRefs = allocateEphemeral(tracker, 15);

            // Allocate strongly retained objects
            List<byte[]> retainedHolder = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                byte[] block = new byte[2048];
                retainedHolder.add(block);
                tracker.trackAllocation(block, "RetainedBlock");
            }
            tracker.registerCollection("SelfTest.retainedHolder", retainedHolder);

            Thread.sleep(200);
            System.gc();
            Thread.sleep(100);
            System.gc();
            Thread.sleep(100);

            RetentionAnalyzer.AnalysisResult result = analyzer.analyze();

            long collectedEphemeral = ephemeralRefs.stream().filter(TrackedObject::isCollected).count();
            assertTrue(collectedEphemeral > 0,
                    "Expected at least some ephemeral objects to be GC-collected, got: " + collectedEphemeral);

            boolean foundByteArraySuspect = result.getSuspects().stream()
                    .anyMatch(s -> s.getMetrics().getClassName().equals("[B")
                            && s.getMetrics().getSurvivingCount() >= 10);
            assertTrue(foundByteArraySuspect,
                    "Expected strongly retained byte[] blocks to be flagged as a leak suspect");

            ReportGenerator reportGenerator = new ReportGenerator(config, logger);
            ReportGenerator.GeneratedReports reports = reportGenerator.generate(result, tracker);

            assertTrue(reports.getTextReportPath() != null && Files.exists(reports.getTextReportPath()),
                    "Text report file must exist");
            assertTrue(reports.getJsonReportPath() != null && Files.exists(reports.getJsonReportPath()),
                    "JSON report file must exist");

            String json = Files.readString(reports.getJsonReportPath());
            assertTrue(json.contains("\"tool\": \"LeakWatch\""), "JSON report must contain tool name");
            assertTrue(json.contains("\"leakSuspects\""), "JSON report must contain leakSuspects array");

            // Keep retainedHolder alive until after assertions
            assertTrue(retainedHolder.size() == 10, "Retained holder size check");
        }

        System.out.println("[PASS] testGcReclamationAndLeakDetection");
    }

    private static List<TrackedObject> allocateEphemeral(AllocationTracker tracker, int count) {
        List<TrackedObject> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Object temp = new EphemeralPayload(i);
            list.add(tracker.trackAllocation(temp, "Ephemeral"));
        }
        return list;
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError("Assertion failed: " + message);
        }
    }

    private static final class EphemeralPayload {
        private final int id;

        EphemeralPayload(int id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return "EphemeralPayload{" + id + "}";
        }
    }
}
