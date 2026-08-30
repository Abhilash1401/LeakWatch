import java.util.List;
public class LeakAnalyzer {
 private static final int MINIMUM_SAMPLES = 6;
 private static final long MIN_GROWTH_BYTES = 20L * 1024L * 1024L;
 public static AnalysisResult analyze(String targetFile, List<MemorySample> samples, int gcEventCount, boolean processStoppedByTool) {
  AnalysisResult r = new AnalysisResult(); r.targetFile=targetFile; r.sampleCount=samples.size(); r.gcEventCount=gcEventCount; r.gcObserved=gcEventCount>0; r.processStoppedByTool=processStoppedByTool;
  if (samples.isEmpty()) return r;
  r.initialMemory=samples.get(0).memoryBytes; r.finalMemory=samples.get(samples.size()-1).memoryBytes;
  for (MemorySample s:samples) r.peakMemory=Math.max(r.peakMemory,s.memoryBytes);
  r.memoryGrowth=r.finalMemory-r.initialMemory; r.continuousGrowth=isStrongUpwardTrend(samples); r.memoryRecoveredAfterGc=hasMeaningfulRecoveryAfterGc(samples);
  r.potentialLeak=samples.size()>=MINIMUM_SAMPLES && r.initialMemory>0 && r.finalMemory>0 && r.memoryGrowth>=MIN_GROWTH_BYTES && r.continuousGrowth && r.gcObserved && !r.memoryRecoveredAfterGc;
  return r;
 }
 private static boolean isStrongUpwardTrend(List<MemorySample> samples) {
  if (samples.size()<MINIMUM_SAMPLES) return false; int inc=0, valid=0;
  for(int i=1;i<samples.size();i++){ long a=samples.get(i-1).memoryBytes,b=samples.get(i).memoryBytes; if(a<=0||b<=0) continue; valid++; if(b>a) inc++; }
  return valid>0 && inc>=Math.ceil(valid*0.80);
 }
 private static boolean hasMeaningfulRecoveryAfterGc(List<MemorySample> samples) {
  long before=-1;
  for(int i=0;i<samples.size();i++){ MemorySample s=samples.get(i); if(s.gcObserved&&i>0) before=samples.get(i-1).memoryBytes; if(before>0&&s.memoryBytes>0&&s.memoryBytes<before*0.85) return true; }
  return false;
 }
}
