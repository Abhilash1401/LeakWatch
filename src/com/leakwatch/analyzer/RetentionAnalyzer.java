package com.leakwatch.analyzer;

import com.leakwatch.config.LeakWatchConfig;
import com.leakwatch.config.LeakWatchLogger;
import com.leakwatch.tracker.AllocationTracker;
import com.leakwatch.tracker.HeapMonitor;
import com.leakwatch.tracker.TrackedObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Performs cross-GC object lifecycle and retention analysis.
 * <p>
 * Compares heap snapshots over time (T1 vs T2), inspects monitored collection growth,
 * evaluates surviving object age and GC survival counts against configured thresholds,
 * and flags suspicious classes as {@link LeakSuspect}s.
 */
public final class RetentionAnalyzer {

    private final LeakWatchConfig config;
    private final LeakWatchLogger logger;
    private final AllocationTracker tracker;
    private final HeapMonitor heapMonitor;
    private final List<HeapMonitor.HeapSnapshot> snapshotHistory = new ArrayList<>();

    public RetentionAnalyzer(
            LeakWatchConfig config,
            LeakWatchLogger logger,
            AllocationTracker tracker,
            HeapMonitor heapMonitor) {
        this.config = config;
        this.logger = logger;
        this.tracker = tracker;
        this.heapMonitor = heapMonitor;
    }

    /**
     * Records a heap snapshot for longitudinal trend analysis.
     */
    public HeapMonitor.HeapSnapshot recordSnapshot() {
        HeapMonitor.HeapSnapshot snapshot = heapMonitor.captureSnapshot();
        snapshotHistory.add(snapshot);
        if (snapshot.getHeapUsagePercent() >= config.getHeapUsageThresholdPercent()) {
            logger.warn("RetentionAnalyzer", String.format(
                    "Heap usage %.1f%% exceeded threshold %.1f%% (used: %.2f MB / max: %.2f MB)",
                    snapshot.getHeapUsagePercent(),
                    config.getHeapUsageThresholdPercent(),
                    snapshot.getHeapUsedBytes() / (1024.0 * 1024.0),
                    snapshot.getHeapMaxBytes() / (1024.0 * 1024.0)));
        }
        return snapshot;
    }

    /**
     * Runs a full retention and leak-detection analysis pass.
     *
     * @return immutable {@link AnalysisResult} containing metrics, suspects, heap trend, and collection growth
     */
    public AnalysisResult analyze() {
        try {
            if (config.isTriggerGcOnAnalysis()) {
                logger.info("RetentionAnalyzer", "Triggering diagnostic GC before retention analysis...");
                heapMonitor.requestDiagnosticGc();
            }

            tracker.refreshLifecycleState();
            HeapMonitor.HeapSnapshot latestSnapshot = recordSnapshot();

            List<TrackedObject> allTracked = tracker.getAllTrackedObjects();
            Map<String, List<TrackedObject>> byClass = new LinkedHashMap<>();
            for (TrackedObject obj : allTracked) {
                byClass.computeIfAbsent(obj.getClassName(), k -> new ArrayList<>()).add(obj);
            }

            List<RetentionMetrics> classMetrics = new ArrayList<>();
            List<LeakSuspect> suspects = new ArrayList<>();

            for (Map.Entry<String, List<TrackedObject>> entry : byClass.entrySet()) {
                RetentionMetrics metrics = computeClassMetrics(entry.getKey(), entry.getValue());
                classMetrics.add(metrics);

                LeakSuspect suspect = evaluateSuspect(metrics);
                if (suspect != null) {
                    suspects.add(suspect);
                    logger.alert("RetentionAnalyzer", String.format(
                            "Potential leak detected [%s]: %s (surviving=%d, rate=%.1f%%, retained=%.2f KB, maxGC=%d)",
                            suspect.getSeverity(),
                            metrics.getClassName(),
                            metrics.getSurvivingCount(),
                            metrics.getSurvivalRatePercent(),
                            metrics.getRetainedBytesEstimate() / 1024.0,
                            metrics.getMaxGcCyclesSurvived()));
                }
            }

            classMetrics.sort(Comparator.comparingLong(RetentionMetrics::getRetainedBytesEstimate).reversed());
            suspects.sort(Comparator.comparingDouble(LeakSuspect::getSuspicionScore).reversed());

            List<CollectionGrowth> collectionGrowths = inspectCollections();
            HeapGrowthSummary heapGrowth = computeHeapGrowth();

            return new AnalysisResult(
                    System.currentTimeMillis(),
                    latestSnapshot,
                    heapGrowth,
                    classMetrics,
                    suspects,
                    collectionGrowths
            );
        } catch (Throwable t) {
            logger.error("RetentionAnalyzer", "Analysis failed safely; returning partial result", t);
            HeapMonitor.HeapSnapshot fallback = heapMonitor.captureSnapshot();
            return new AnalysisResult(
                    System.currentTimeMillis(),
                    fallback,
                    new HeapGrowthSummary(0L, 0.0, false),
                    Collections.emptyList(),
                    Collections.emptyList(),
                    Collections.emptyList()
            );
        }
    }

    private RetentionMetrics computeClassMetrics(String className, List<TrackedObject> objects) {
        int total = objects.size();
        int surviving = 0;
        int collected = 0;
        int agedSurviving = 0;
        long retainedBytes = 0L;
        long maxAge = 0L;
        long sumSurvivingAge = 0L;
        int maxGcSurvived = 0;

        Map<String, Integer> siteCounts = new LinkedHashMap<>();
        String sampleStack = "";

        for (TrackedObject obj : objects) {
            if (obj.isAlive()) {
                surviving++;
                long age = obj.getAgeMillis();
                retainedBytes += obj.getEstimatedBytes();
                sumSurvivingAge += age;
                if (age > maxAge) {
                    maxAge = age;
                }
                if (age >= config.getObjectAgeThresholdMs()) {
                    agedSurviving++;
                }
                if (obj.getGcCyclesSurvived() > maxGcSurvived) {
                    maxGcSurvived = obj.getGcCyclesSurvived();
                }
                siteCounts.merge(obj.getAllocationSite(), 1, Integer::sum);
                if (sampleStack.isEmpty()) {
                    sampleStack = obj.getStackTrace();
                }
            } else {
                collected++;
            }
        }

        double avgAge = surviving > 0 ? (double) sumSurvivingAge / surviving : 0.0;
        double survivalRate = total > 0 ? (surviving * 100.0) / total : 0.0;

        List<String> topSites = siteCounts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(3)
                .map(e -> e.getKey() + " (" + e.getValue() + "x)")
                .collect(Collectors.toList());

        return new RetentionMetrics(
                className,
                total,
                surviving,
                collected,
                agedSurviving,
                retainedBytes,
                maxAge,
                avgAge,
                maxGcSurvived,
                survivalRate,
                topSites,
                sampleStack
        );
    }

    private LeakSuspect evaluateSuspect(RetentionMetrics metrics) {
        if (metrics.getSurvivingCount() < config.getSuspectInstanceThreshold()) {
            return null;
        }

        boolean highSurvival = metrics.getSurvivalRatePercent() >= 65.0;
        boolean exceededAge = metrics.getAgedSurvivingCount() >= config.getSuspectInstanceThreshold()
                || metrics.getMaxAgeMillis() >= config.getObjectAgeThresholdMs();
        boolean exceededGc = metrics.getMaxGcCyclesSurvived() >= config.getGcSurvivalThreshold();

        if (!highSurvival && !(exceededAge && exceededGc)) {
            return null;
        }

        double score = (metrics.getSurvivalRatePercent() * 0.45)
                + Math.min(30.0, metrics.getSurvivingCount() * 0.5)
                + Math.min(25.0, metrics.getMaxGcCyclesSurvived() * 5.0);

        LeakSeverity severity;
        if (score >= 85.0 || metrics.getRetainedBytesEstimate() >= 2L * 1024L * 1024L) {
            severity = LeakSeverity.CRITICAL;
        } else if (score >= 70.0) {
            severity = LeakSeverity.HIGH;
        } else if (score >= 50.0) {
            severity = LeakSeverity.MEDIUM;
        } else {
            severity = LeakSeverity.LOW;
        }

        String reason = String.format(
                "%.1f%% of tracked instances (%d/%d) survived GC (max %d GC cycles, max age %d ms, ~%.2f KB retained)",
                metrics.getSurvivalRatePercent(),
                metrics.getSurvivingCount(),
                metrics.getTotalAllocatedCount(),
                metrics.getMaxGcCyclesSurvived(),
                metrics.getMaxAgeMillis(),
                metrics.getRetainedBytesEstimate() / 1024.0
        );

        return new LeakSuspect(metrics, severity, score, reason);
    }

    private List<CollectionGrowth> inspectCollections() {
        List<CollectionGrowth> list = new ArrayList<>();
        for (AllocationTracker.MonitoredCollection mc : tracker.getMonitoredCollections()) {
            int current = mc.getCurrentSize();
            int delta = current >= 0 ? current - mc.getInitialSize() : 0;
            boolean growing = current >= 0 && delta >= config.getSuspectInstanceThreshold();
            list.add(new CollectionGrowth(
                    mc.getName(),
                    mc.isAlive(),
                    mc.getInitialSize(),
                    current,
                    mc.getPeakSize(),
                    delta,
                    growing
            ));
        }
        return list;
    }

    private HeapGrowthSummary computeHeapGrowth() {
        if (snapshotHistory.size() < 2) {
            return new HeapGrowthSummary(0L, 0.0, false);
        }
        HeapMonitor.HeapSnapshot first = snapshotHistory.get(0);
        HeapMonitor.HeapSnapshot last = snapshotHistory.get(snapshotHistory.size() - 1);
        long deltaBytes = last.getHeapUsedBytes() - first.getHeapUsedBytes();
        double deltaPercent = first.getHeapUsedBytes() > 0
                ? (deltaBytes * 100.0) / first.getHeapUsedBytes()
                : 0.0;
        boolean sustainedGrowth = deltaBytes > 0 && last.getHeapUsagePercent() >= 50.0;
        return new HeapGrowthSummary(deltaBytes, deltaPercent, sustainedGrowth);
    }

    public List<HeapMonitor.HeapSnapshot> getSnapshotHistory() {
        return Collections.unmodifiableList(snapshotHistory);
    }

    /**
     * Growth metrics for a registered collection or map.
     */
    public static final class CollectionGrowth {
        private final String name;
        private final boolean alive;
        private final int initialSize;
        private final int currentSize;
        private final int peakSize;
        private final int delta;
        private final boolean suspiciousGrowth;

        public CollectionGrowth(
                String name,
                boolean alive,
                int initialSize,
                int currentSize,
                int peakSize,
                int delta,
                boolean suspiciousGrowth) {
            this.name = name;
            this.alive = alive;
            this.initialSize = initialSize;
            this.currentSize = currentSize;
            this.peakSize = peakSize;
            this.delta = delta;
            this.suspiciousGrowth = suspiciousGrowth;
        }

        public String getName() {
            return name;
        }

        public boolean isAlive() {
            return alive;
        }

        public int getInitialSize() {
            return initialSize;
        }

        public int getCurrentSize() {
            return currentSize;
        }

        public int getPeakSize() {
            return peakSize;
        }

        public int getDelta() {
            return delta;
        }

        public boolean isSuspiciousGrowth() {
            return suspiciousGrowth;
        }
    }

    /**
     * Summary of heap usage change between first (T1) and latest (T2) snapshots.
     */
    public static final class HeapGrowthSummary {
        private final long deltaBytes;
        private final double deltaPercent;
        private final boolean sustainedGrowth;

        public HeapGrowthSummary(long deltaBytes, double deltaPercent, boolean sustainedGrowth) {
            this.deltaBytes = deltaBytes;
            this.deltaPercent = deltaPercent;
            this.sustainedGrowth = sustainedGrowth;
        }

        public long getDeltaBytes() {
            return deltaBytes;
        }

        public double getDeltaPercent() {
            return deltaPercent;
        }

        public boolean isSustainedGrowth() {
            return sustainedGrowth;
        }
    }

    /**
     * Complete result of a retention analysis pass.
     */
    public static final class AnalysisResult {
        private final long timestampMillis;
        private final HeapMonitor.HeapSnapshot latestSnapshot;
        private final HeapGrowthSummary heapGrowth;
        private final List<RetentionMetrics> classMetrics;
        private final List<LeakSuspect> suspects;
        private final List<CollectionGrowth> collectionGrowths;

        public AnalysisResult(
                long timestampMillis,
                HeapMonitor.HeapSnapshot latestSnapshot,
                HeapGrowthSummary heapGrowth,
                List<RetentionMetrics> classMetrics,
                List<LeakSuspect> suspects,
                List<CollectionGrowth> collectionGrowths) {
            this.timestampMillis = timestampMillis;
            this.latestSnapshot = latestSnapshot;
            this.heapGrowth = heapGrowth;
            this.classMetrics = Collections.unmodifiableList(classMetrics);
            this.suspects = Collections.unmodifiableList(suspects);
            this.collectionGrowths = Collections.unmodifiableList(collectionGrowths);
        }

        public long getTimestampMillis() {
            return timestampMillis;
        }

        public HeapMonitor.HeapSnapshot getLatestSnapshot() {
            return latestSnapshot;
        }

        public HeapGrowthSummary getHeapGrowth() {
            return heapGrowth;
        }

        public List<RetentionMetrics> getClassMetrics() {
            return classMetrics;
        }

        public List<LeakSuspect> getSuspects() {
            return suspects;
        }

        public List<CollectionGrowth> getCollectionGrowths() {
            return collectionGrowths;
        }
    }
}
