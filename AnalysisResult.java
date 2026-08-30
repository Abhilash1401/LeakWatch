public class AnalysisResult {
 public String targetFile; public long initialMemory, finalMemory, peakMemory, memoryGrowth, monitoringDurationMs;
 public int sampleCount, gcEventCount;
 public boolean continuousGrowth, gcObserved, memoryRecoveredAfterGc, potentialLeak, processStoppedByTool;
}
