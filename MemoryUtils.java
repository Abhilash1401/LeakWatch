import java.util.Locale;
public class MemoryUtils {
 public static String formatBytes(long bytes) {
  if (bytes <= 0) return "Unavailable";
  return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
 }
}
