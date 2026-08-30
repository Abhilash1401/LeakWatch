import java.io.File;
public class Main {
 public static void main(String[] args) {
  Header.print();
  String filePath = FileSelector.selectJavaFile();
  if (filePath == null) { System.out.println("\nNo Java file selected. LeakWatch closed."); return; }
  File target = new File(filePath);
  System.out.println("\nSelected File : " + target.getAbsolutePath());
  System.out.println("\n[1] COMPILING...");
  if (!JavaRunner.compile(filePath)) { System.out.println("\nCompilation Failed."); Report.printCompilationFailure(target.getName()); return; }
  System.out.println("Compilation Completed ✓");
  System.out.println("\n[2] STARTING TARGET APPLICATION...");
  JavaRunner.RunResult runResult = JavaRunner.run(filePath);
  if (runResult == null) { System.out.println("Unable to start target application."); return; }
  System.out.println("Application Started ✓");
  System.out.println("Process ID : " + runResult.process.pid());
  System.out.println("\n[3] MEMORY & GC MONITORING STARTED...");
  System.out.println("--------------------------------------------------");
  GCMonitor gcMonitor = new GCMonitor(runResult.gcLogFile);
  MemoryMonitor memoryMonitor = new MemoryMonitor(runResult.process, gcMonitor, target.getName());
  AnalysisResult result = memoryMonitor.startMonitoring();
  System.out.println("\n[4] GENERATING FINAL REPORT...");
  Report.print(result);
  System.out.println("\nLeakWatch finished.");
 }
}
