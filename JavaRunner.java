import java.io.File;
import java.nio.file.Files;
public class JavaRunner {
 public static class RunResult {
  public final Process process; public final File gcLogFile;
  public RunResult(Process process, File gcLogFile) { this.process = process; this.gcLogFile = gcLogFile; }
 }
 public static boolean compile(String filePath) {
  try {
   ProcessBuilder builder = new ProcessBuilder("javac", filePath); builder.inheritIO();
   return builder.start().waitFor() == 0;
  } catch (Exception e) { System.out.println("Compilation Error: " + e.getMessage()); return false; }
 }
 public static RunResult run(String filePath) {
  try {
   File source = new File(filePath); File dir = source.getParentFile();
   String name = source.getName(); String className = name.substring(0, name.lastIndexOf('.'));
   File gcLog = new File(dir, "leakwatch_gc.log"); Files.deleteIfExists(gcLog.toPath());
   ProcessBuilder builder = new ProcessBuilder("java", "-Xlog:gc*:file=leakwatch_gc.log:time,uptime,level,tags", "-cp", ".", className);
   builder.directory(dir); builder.inheritIO();
   return new RunResult(builder.start(), gcLog);
  } catch (Exception e) { System.out.println("Execution Error: " + e.getMessage()); System.out.println("JDK 11+ is recommended."); return null; }
 }
}
