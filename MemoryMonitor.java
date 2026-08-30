import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class MemoryMonitor {

    private final Process process;
    private final GCMonitor gcMonitor;
    private final String targetFile;

    private final List<MemorySample> samples = new ArrayList<>();

    private static final int SAMPLE_INTERVAL_MS = 2000;

    public MemoryMonitor(Process process,
                         GCMonitor gcMonitor,
                         String targetFile) {
        this.process = process;
        this.gcMonitor = gcMonitor;
        this.targetFile = targetFile;
    }

    public AnalysisResult startMonitoring() {

        long startTime = System.currentTimeMillis();
        boolean potentialLeak = false;
        boolean processStoppedByTool = false;

        while (process.isAlive()) {

            long memory = readProcessMemory(process.pid());
            boolean newGc = gcMonitor.hasNewGcEvent();

            MemorySample sample =
                    new MemorySample(
                            System.currentTimeMillis(),
                            memory,
                            newGc
                    );

            samples.add(sample);

            System.out.print(
                    "Memory Usage : "
                            + MemoryUtils.formatBytes(memory)
            );

            if (newGc) {
                System.out.print("   [GC activity detected]");
            }

            System.out.println();

            AnalysisResult current =
                    LeakAnalyzer.analyze(
                            targetFile,
                            samples,
                            gcMonitor.getGcEventCount(),
                            false
                    );

            if (current.potentialLeak) {

                potentialLeak = true;

                System.out.println();
                System.out.println(
                        "⚠ POTENTIAL MEMORY LEAK PATTERN DETECTED"
                );

                System.out.println(
                        "Reason: Memory continuously increased "
                                + "and did not show expected recovery "
                                + "after GC activity."
                );

                System.out.println(
                        "\nStopping target process..."
                );

                process.destroy();

                try {
                    if (!process.waitFor(
                            3,
                            TimeUnit.SECONDS
                    )) {
                        process.destroyForcibly();
                    }

                } catch (InterruptedException e) {

                    Thread.currentThread().interrupt();
                    process.destroyForcibly();
                }

                processStoppedByTool = true;
                break;
            }

            try {
                Thread.sleep(SAMPLE_INTERVAL_MS);

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
                process.destroyForcibly();
                break;
            }
        }

        long endTime = System.currentTimeMillis();

        if (!potentialLeak) {
            System.out.println();
            System.out.println(
                    "✓ Target program completed normally."
            );
        }

        AnalysisResult result =
                LeakAnalyzer.analyze(
                        targetFile,
                        samples,
                        gcMonitor.getGcEventCount(),
                        processStoppedByTool
                );

        result.monitoringDurationMs =
                endTime - startTime;

        return result;
    }


    // Detect operating system and read target process memory
    private long readProcessMemory(long pid) {

        String os =
                System.getProperty("os.name")
                        .toLowerCase();

        if (os.contains("win")) {

            return readWithPowerShell(pid);

        } else {

            return readWithPs(pid);
        }
    }


    // Linux / macOS memory reading
    private long readWithPs(long pid) {

        try {

            Process p =
                    new ProcessBuilder(
                            "sh",
                            "-c",
                            "ps -o rss= -p " + pid
                    ).start();

            try (
                    BufferedReader reader =
                            new BufferedReader(
                                    new InputStreamReader(
                                            p.getInputStream()
                                    )
                            )
            ) {

                String line = reader.readLine();

                p.waitFor();

                if (
                        line != null
                                && !line.trim().isEmpty()
                ) {

                    // RSS returned in KB
                    return Long.parseLong(
                            line.trim()
                    ) * 1024L;
                }
            }

        } catch (Exception ignored) {
        }

        return 0;
    }


    // Windows memory reading using PowerShell
    private long readWithPowerShell(long pid) {

        try {

            ProcessBuilder builder =
                    new ProcessBuilder(
                            "powershell",
                            "-NoProfile",
                            "-Command",
                            "(Get-Process -Id "
                                    + pid
                                    + ").WorkingSet64"
                    );

            Process p = builder.start();

            try (
                    BufferedReader reader =
                            new BufferedReader(
                                    new InputStreamReader(
                                            p.getInputStream()
                                    )
                            )
            ) {

                String line = reader.readLine();

                p.waitFor();

                if (
                        line != null
                                && !line.trim().isEmpty()
                ) {

                    return Long.parseLong(
                            line.trim()
                    );
                }
            }

        } catch (Exception e) {

            System.out.println(
                    "Windows memory monitoring error: "
                            + e.getMessage()
            );
        }

        return 0;
    }
}
