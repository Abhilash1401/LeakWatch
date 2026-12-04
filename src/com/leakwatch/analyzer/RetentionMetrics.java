package com.leakwatch.analyzer;

import java.util.Collections;
import java.util.List;

/**
 * Aggregated retention metrics for a single tracked class across GC cycles.
 */
public final class RetentionMetrics {

    private final String className;
    private final int totalAllocatedCount;
    private final int survivingCount;
    private final int collectedCount;
    private final int agedSurvivingCount;
    private final long retainedBytesEstimate;
    private final long maxAgeMillis;
    private final double avgAgeMillis;
    private final int maxGcCyclesSurvived;
    private final double survivalRatePercent;
    private final List<String> topAllocationSites;
    private final String sampleStackTrace;

    public RetentionMetrics(
            String className,
            int totalAllocatedCount,
            int survivingCount,
            int collectedCount,
            int agedSurvivingCount,
            long retainedBytesEstimate,
            long maxAgeMillis,
            double avgAgeMillis,
            int maxGcCyclesSurvived,
            double survivalRatePercent,
            List<String> topAllocationSites,
            String sampleStackTrace) {
        this.className = className;
        this.totalAllocatedCount = totalAllocatedCount;
        this.survivingCount = survivingCount;
        this.collectedCount = collectedCount;
        this.agedSurvivingCount = agedSurvivingCount;
        this.retainedBytesEstimate = retainedBytesEstimate;
        this.maxAgeMillis = maxAgeMillis;
        this.avgAgeMillis = avgAgeMillis;
        this.maxGcCyclesSurvived = maxGcCyclesSurvived;
        this.survivalRatePercent = survivalRatePercent;
        this.topAllocationSites = Collections.unmodifiableList(topAllocationSites);
        this.sampleStackTrace = sampleStackTrace;
    }

    public String getClassName() {
        return className;
    }

    public int getTotalAllocatedCount() {
        return totalAllocatedCount;
    }

    public int getSurvivingCount() {
        return survivingCount;
    }

    public int getCollectedCount() {
        return collectedCount;
    }

    public int getAgedSurvivingCount() {
        return agedSurvivingCount;
    }

    public long getRetainedBytesEstimate() {
        return retainedBytesEstimate;
    }

    public long getMaxAgeMillis() {
        return maxAgeMillis;
    }

    public double getAvgAgeMillis() {
        return avgAgeMillis;
    }

    public int getMaxGcCyclesSurvived() {
        return maxGcCyclesSurvived;
    }

    public double getSurvivalRatePercent() {
        return survivalRatePercent;
    }

    public List<String> getTopAllocationSites() {
        return topAllocationSites;
    }

    public String getSampleStackTrace() {
        return sampleStackTrace;
    }
}
