import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
public class GCMonitor {
 private final File gcLogFile; private int previousGcEvents = 0;
 public GCMonitor(File gcLogFile) { this.gcLogFile = gcLogFile; }
 public int getGcEventCount() {
  if (gcLogFile == null || !gcLogFile.exists()) return 0;
  try {
   String text = Files.readString(gcLogFile.toPath(), StandardCharsets.UTF_8); int count = 0;
   for (String line : text.split("\\R")) if (line.contains("[gc,start]") || line.contains("Pause Young") || line.contains("Pause Full")) count++;
   return count;
  } catch (Exception e) { return previousGcEvents; }
 }
 public boolean hasNewGcEvent() {
  int current = getGcEventCount(); boolean changed = current > previousGcEvents; previousGcEvents = current; return changed;
 }
}
