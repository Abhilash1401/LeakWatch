package com.leakwatch.analyzer;

/**
 * Represents a flagged memory leak suspect with severity, diagnostic rationale,
 * and underlying {@link RetentionMetrics}.
 */
public final class LeakSuspect {

    private final RetentionMetrics metrics;
    private final LeakSeverity severity;
    private final double suspicionScore;
    private final String reason;

    public LeakSuspect(
            RetentionMetrics metrics,
            LeakSeverity severity,
            double suspicionScore,
            String reason) {
        this.metrics = metrics;
        this.severity = severity;
        this.suspicionScore = suspicionScore;
        this.reason = reason;
    }

    public RetentionMetrics getMetrics() {
        return metrics;
    }

    public LeakSeverity getSeverity() {
        return severity;
    }

    public double getSuspicionScore() {
        return suspicionScore;
    }

    public String getReason() {
        return reason;
    }
}
