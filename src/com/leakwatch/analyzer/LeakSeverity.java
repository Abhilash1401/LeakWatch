package com.leakwatch.analyzer;

/**
 * Severity classification for a detected memory leak suspect.
 */
public enum LeakSeverity {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL
}
