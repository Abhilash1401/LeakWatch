public class MemorySample {
 public final long timestamp; public final long memoryBytes; public final boolean gcObserved;
 public MemorySample(long timestamp, long memoryBytes, boolean gcObserved) { this.timestamp=timestamp; this.memoryBytes=memoryBytes; this.gcObserved=gcObserved; }
}
