package com.leakwatch.report;

import com.leakwatch.agent.LeakWatchAgent;
import com.leakwatch.analyzer.LeakSuspect;
import com.leakwatch.analyzer.RetentionAnalyzer;
import com.leakwatch.analyzer.RetentionMetrics;
import com.leakwatch.config.LeakWatchConfig;
import com.leakwatch.config.LeakWatchLogger;
import com.leakwatch.tracker.AllocationTracker;
import com.leakwatch.tracker.HeapMonitor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Generates LeakWatch diagnostic reports in three formats using 100% pure Java:
 * <ol>
 *   <li>Structured console summary</li>
 *   <li>Timestamped plain-text diagnostic report ({@code .txt})</li>
 *   <li>Timestamped JSON diagnostic report ({@code .json})</li>
 * </ol>
 */
public final class ReportGenerator {

    private static final DateTimeFormatter FILE_STAMP_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());

    private static final DateTimeFormatter ISO_FMT =
            DateTimeFormatter.ISO_INSTANT;

    private final LeakWatchConfig config;
    private final LeakWatchLogger logger;

    public ReportGenerator(LeakWatchConfig config, LeakWatchLogger logger) {
        this.config = config;
        this.logger = logger;
    }

    /**
     * Generates console output, a timestamped text report, and a timestamped JSON report.
     *
     * @param result  analysis result
     * @param tracker allocation tracker for global counters
     * @return paths of the generated report files
     */
    public GeneratedReports generate(RetentionAnalyzer.AnalysisResult result, AllocationTracker tracker) {
        String textReport = buildTextReport(result, tracker);
        String jsonReport = buildJsonReport(result, tracker);

        System.out.println();
        System.out.println(textReport);

        Path txtPath = null;
        Path jsonPath = null;
        try {
            Files.createDirectories(config.getOutputDirectory());
            String stamp = FILE_STAMP_FMT.format(Instant.ofEpochMilli(result.getTimestampMillis()));
            txtPath = config.getOutputDirectory().resolve("leakwatch-report-" + stamp + ".txt");
            jsonPath = config.getOutputDirectory().resolve("leakwatch-report-" + stamp + ".json");

            Files.writeString(txtPath, textReport, StandardCharsets.UTF_8);
            Files.writeString(jsonPath, jsonReport, StandardCharsets.UTF_8);

            logger.info("ReportGenerator", "Text report written to: " + txtPath.toAbsolutePath());
            logger.info("ReportGenerator", "JSON report written to: " + jsonPath.toAbsolutePath());
        } catch (IOException e) {
            logger.error("ReportGenerator", "Failed to write diagnostic report files", e);
        }

        return new GeneratedReports(txtPath, jsonPath);
    }

    private String buildTextReport(RetentionAnalyzer.AnalysisResult result, AllocationTracker tracker) {
        StringBuilder sb = new StringBuilder();
        HeapMonitor.HeapSnapshot snap = result.getLatestSnapshot();
        RetentionAnalyzer.HeapGrowthSummary growth = result.getHeapGrowth();

        sb.append("================================================================================\n");
        sb.append("                    LEAKWATCH MEMORY DIAGNOSTIC REPORT\n");
        sb.append("================================================================================\n");
        sb.append("Timestamp          : ").append(ISO_FMT.format(Instant.ofEpochMilli(result.getTimestampMillis()))).append('\n');
        sb.append("Target Workload    : ").append(config.getTargetWorkloadName()).append('\n');
        sb.append("Execution Mode     : ").append(config.getMode()).append('\n');
        sb.append("Java Agent         : ").append(LeakWatchAgent.isAgentAttached() ? "ATTACHED" : "IN-PROCESS (No -javaagent)").append('\n');
        sb.append(String.format(Locale.US, "Heap Usage         : %.2f MB / %.2f MB (%.1f%% of max %.2f MB)%n",
                snap.getHeapUsedBytes() / (1024.0 * 1024.0),
                snap.getHeapCommittedBytes() / (1024.0 * 1024.0),
                snap.getHeapUsagePercent(),
                snap.getHeapMaxBytes() / (1024.0 * 1024.0)));
        sb.append(String.format(Locale.US, "Heap Growth (T1->T2): %+.2f KB (%+.1f%%)%n",
                growth.getDeltaBytes() / 1024.0, growth.getDeltaPercent()));
        sb.append("Total GC Count/Time: ").append(snap.getTotalGcCount())
                .append(" cycles / ").append(snap.getTotalGcTimeMillis()).append(" ms\n");
        sb.append("Tracked Objects    : ").append(tracker.getTotalTrackedCount())
                .append(" allocated, ").append(tracker.getTotalCollectedCount()).append(" GC-collected\n");
        sb.append(String.format(Locale.US, "Tracked Alloc Vol  : %.2f KB%n",
                tracker.getTotalAllocatedBytes() / 1024.0));
        sb.append('\n');

        sb.append("--- CLASS RETENTION SUMMARY ---\n");
        sb.append(String.format("%-42s %7s %7s %7s %8s %10s %6s%n",
                "Class", "Alloc", "Alive", "Freed", "Surv%", "RetainedKB", "MaxGC"));
        sb.append("--------------------------------------------------------------------------------\n");
        for (RetentionMetrics m : result.getClassMetrics()) {
            sb.append(String.format(Locale.US, "%-42s %7d %7d %7d %7.1f%% %10.2f %6d%n",
                    truncate(m.getClassName(), 42),
                    m.getTotalAllocatedCount(),
                    m.getSurvivingCount(),
                    m.getCollectedCount(),
                    m.getSurvivalRatePercent(),
                    m.getRetainedBytesEstimate() / 1024.0,
                    m.getMaxGcCyclesSurvived()));
        }
        sb.append('\n');

        if (!result.getCollectionGrowths().isEmpty()) {
            sb.append("--- MONITORED COLLECTIONS / CACHES ---\n");
            for (RetentionAnalyzer.CollectionGrowth cg : result.getCollectionGrowths()) {
                sb.append(String.format("  * %-30s | alive=%-5s | initial=%d | current=%d | peak=%d | delta=%+d%s%n",
                        cg.getName(),
                        cg.isAlive(),
                        cg.getInitialSize(),
                        cg.getCurrentSize(),
                        cg.getPeakSize(),
                        cg.getDelta(),
                        cg.isSuspiciousGrowth() ? " [GROWING]" : ""));
            }
            sb.append('\n');
        }

        sb.append("--- DETECTED LEAK SUSPECTS (").append(result.getSuspects().size()).append(") ---\n");
        if (result.getSuspects().isEmpty()) {
            sb.append("  No memory leak suspects detected above configured thresholds.\n");
        } else {
            int idx = 1;
            for (LeakSuspect suspect : result.getSuspects()) {
                RetentionMetrics m = suspect.getMetrics();
                sb.append(String.format(Locale.US, "[%d] [%s] %s (score=%.1f)%n",
                        idx++, suspect.getSeverity(), m.getClassName(), suspect.getSuspicionScore()));
                sb.append("    Reason          : ").append(suspect.getReason()).append('\n');
                sb.append("    Top Alloc Sites : ").append(String.join(", ", m.getTopAllocationSites())).append('\n');
                if (!m.getSampleStackTrace().isEmpty()) {
                    sb.append("    Sample Stack    :\n");
                    for (String line : m.getSampleStackTrace().split("\n")) {
                        sb.append("      at ").append(line).append('\n');
                    }
                }
                sb.append('\n');
            }
        }
        sb.append("================================================================================\n");
        return sb.toString();
    }

    private String buildJsonReport(RetentionAnalyzer.AnalysisResult result, AllocationTracker tracker) {
        StringBuilder sb = new StringBuilder();
        HeapMonitor.HeapSnapshot snap = result.getLatestSnapshot();
        RetentionAnalyzer.HeapGrowthSummary growth = result.getHeapGrowth();

        sb.append("{\n");
        sb.append("  \"tool\": \"LeakWatch\",\n");
        sb.append("  \"timestamp\": \"").append(escapeJson(ISO_FMT.format(Instant.ofEpochMilli(result.getTimestampMillis())))).append("\",\n");
        sb.append("  \"targetWorkload\": \"").append(escapeJson(config.getTargetWorkloadName())).append("\",\n");
        sb.append("  \"mode\": \"").append(config.getMode().name()).append("\",\n");
        sb.append("  \"agentAttached\": ").append(LeakWatchAgent.isAgentAttached()).append(",\n");

        sb.append("  \"heap\": {\n");
        sb.append("    \"usedBytes\": ").append(snap.getHeapUsedBytes()).append(",\n");
        sb.append("    \"committedBytes\": ").append(snap.getHeapCommittedBytes()).append(",\n");
        sb.append("    \"maxBytes\": ").append(snap.getHeapMaxBytes()).append(",\n");
        sb.append(String.format(Locale.US, "    \"usagePercent\": %.2f,%n", snap.getHeapUsagePercent()));
        sb.append("    \"growthDeltaBytes\": ").append(growth.getDeltaBytes()).append(",\n");
        sb.append(String.format(Locale.US, "    \"growthDeltaPercent\": %.2f,%n", growth.getDeltaPercent()));
        sb.append("    \"totalGcCount\": ").append(snap.getTotalGcCount()).append(",\n");
        sb.append("    \"totalGcTimeMillis\": ").append(snap.getTotalGcTimeMillis()).append("\n");
        sb.append("  },\n");

        sb.append("  \"trackingSummary\": {\n");
        sb.append("    \"totalTrackedAllocations\": ").append(tracker.getTotalTrackedCount()).append(",\n");
        sb.append("    \"totalCollectedObjects\": ").append(tracker.getTotalCollectedCount()).append(",\n");
        sb.append("    \"totalAllocatedBytes\": ").append(tracker.getTotalAllocatedBytes()).append("\n");
        sb.append("  },\n");

        sb.append("  \"monitoredCollections\": [\n");
        List<RetentionAnalyzer.CollectionGrowth> collections = result.getCollectionGrowths();
        for (int i = 0; i < collections.size(); i++) {
            RetentionAnalyzer.CollectionGrowth cg = collections.get(i);
            sb.append("    {\n");
            sb.append("      \"name\": \"").append(escapeJson(cg.getName())).append("\",\n");
            sb.append("      \"alive\": ").append(cg.isAlive()).append(",\n");
            sb.append("      \"initialSize\": ").append(cg.getInitialSize()).append(",\n");
            sb.append("      \"currentSize\": ").append(cg.getCurrentSize()).append(",\n");
            sb.append("      \"peakSize\": ").append(cg.getPeakSize()).append(",\n");
            sb.append("      \"delta\": ").append(cg.getDelta()).append(",\n");
            sb.append("      \"suspiciousGrowth\": ").append(cg.isSuspiciousGrowth()).append("\n");
            sb.append("    }").append(i < collections.size() - 1 ? "," : "").append('\n');
        }
        sb.append("  ],\n");

        sb.append("  \"leakSuspects\": [\n");
        List<LeakSuspect> suspects = result.getSuspects();
        for (int i = 0; i < suspects.size(); i++) {
            LeakSuspect s = suspects.get(i);
            RetentionMetrics m = s.getMetrics();
            sb.append("    {\n");
            sb.append("      \"className\": \"").append(escapeJson(m.getClassName())).append("\",\n");
            sb.append("      \"severity\": \"").append(s.getSeverity().name()).append("\",\n");
            sb.append(String.format(Locale.US, "      \"suspicionScore\": %.2f,%n", s.getSuspicionScore()));
            sb.append("      \"reason\": \"").append(escapeJson(s.getReason())).append("\",\n");
            sb.append("      \"totalAllocated\": ").append(m.getTotalAllocatedCount()).append(",\n");
            sb.append("      \"survivingCount\": ").append(m.getSurvivingCount()).append(",\n");
            sb.append("      \"collectedCount\": ").append(m.getCollectedCount()).append(",\n");
            sb.append(String.format(Locale.US, "      \"survivalRatePercent\": %.2f,%n", m.getSurvivalRatePercent()));
            sb.append("      \"retainedBytesEstimate\": ").append(m.getRetainedBytesEstimate()).append(",\n");
            sb.append("      \"maxAgeMillis\": ").append(m.getMaxAgeMillis()).append(",\n");
            sb.append("      \"maxGcCyclesSurvived\": ").append(m.getMaxGcCyclesSurvived()).append(",\n");
            sb.append("      \"sampleStackTrace\": \"").append(escapeJson(m.getSampleStackTrace())).append("\"\n");
            sb.append("    }").append(i < suspects.size() - 1 ? "," : "").append('\n');
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    private static String truncate(String s, int maxLen) {
        if (s.length() <= maxLen) {
            return s;
        }
        return "..." + s.substring(s.length() - (maxLen - 3));
    }

    private static String escapeJson(String input) {
        if (input == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }

    /**
     * Paths to the generated diagnostic report files.
     */
    public static final class GeneratedReports {
        private final Path textReportPath;
        private final Path jsonReportPath;

        public GeneratedReports(Path textReportPath, Path jsonReportPath) {
            this.textReportPath = textReportPath;
            this.jsonReportPath = jsonReportPath;
        }

        public Path getTextReportPath() {
            return textReportPath;
        }

        public Path getJsonReportPath() {
            return jsonReportPath;
        }
    }
}
