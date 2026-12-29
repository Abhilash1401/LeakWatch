package com.leakwatch.tracker;

import com.leakwatch.config.LeakWatchLogger;
import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

import javax.management.MBeanServerConnection;
import javax.management.ObjectName;
import javax.management.remote.JMXConnector;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Pure-Java remote JVM leak checker using the JDK Attach API
 * ({@link VirtualMachine}) and JMX ({@link MemoryMXBean},
 * {@link GarbageCollectorMXBean}, and {@code DiagnosticCommand} {@code gcClassHistogram}).
 * <p>
 * Attaches to a running Java process by PID, samples heap and GC metrics over
 * an observation window, compares T1 vs T2 class histograms, and produces a
 * clear {@code LEAKING} or {@code SAFE} verdict.
 */
public final class PidLeakChecker {

    private static final Pattern HISTOGRAM_LINE = Pattern.compile(
            "^\\s*\\d+:\\s+(\\d+)\\s+(\\d+)\\s+(.+?)\\s*$");

    private PidLeakChecker() {
    }

    /**
     * Lists all locally running Java processes visible to the Attach API.
     */
    public static List<JavaProcessInfo> listJavaProcesses() {
        Map<String, JavaProcessInfo> discovered = new LinkedHashMap<>();

        for (VirtualMachineDescriptor desc : VirtualMachine.list()) {
            String display = desc.displayName();
            if (display == null || display.isBlank()) {
                display = readProcCommandLine(desc.id());
            }
            if (display == null || display.isBlank()) {
                display = "<Java process>";
            }
            discovered.put(desc.id(), new JavaProcessInfo(desc.id(), display));
        }

        // Attach API descriptors are the most accurate source, but /proc discovery
        // keeps locally running JVMs visible even when Attach API metadata is
        // incomplete or restricted.
        try (java.util.stream.Stream<Path> entries = Files.list(Paths.get("/proc"))) {
            entries.filter(path -> path.getFileName().toString().matches("\\d+"))
                    .forEach(path -> {
                        String pid = path.getFileName().toString();
                        if (discovered.containsKey(pid)) {
                            return;
                        }
                        String cmd = readProcCommandLine(pid);
                        if (cmd != null && looksLikeJavaCommand(cmd)) {
                            discovered.put(pid, new JavaProcessInfo(pid, cmd));
                        }
                    });
        } catch (Exception ignored) {
            // Non-Linux or restricted /proc: Attach API results remain available.
        }

        List<JavaProcessInfo> list = new ArrayList<>(discovered.values());
        list.sort(Comparator.comparingInt(p -> Integer.parseInt(p.pid)));
        return list;
    }

    private static String readProcCommandLine(String pid) {
        try {
            byte[] bytes = Files.readAllBytes(Paths.get("/proc", pid, "cmdline"));
            if (bytes.length == 0) {
                return null;
            }
            String cmd = new String(bytes).replace('\0', ' ').trim();
            return cmd.isBlank() ? null : cmd;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean looksLikeJavaCommand(String cmd) {
        String lower = cmd.toLowerCase(Locale.ROOT);
        return lower.contains("/java ") || lower.endsWith("/java")
                || lower.contains("/jshell ") || lower.endsWith("/jshell")
                || lower.contains("/jdk") && lower.contains("bin/");
    }

    /**
     * Attaches to the target Java PID, monitors heap & class histogram growth over
     * {@code durationSeconds}, and returns a {@link PidCheckResult} with a
     * {@code LEAKING} or {@code SAFE} verdict.
     */
    public static PidCheckResult checkPid(
            String pid,
            int durationSeconds,
            double heapThresholdPercent,
            LeakWatchLogger logger) throws Exception {

        if (pid == null || pid.isBlank()) {
            throw new IllegalArgumentException("PID must not be blank");
        }
        try {
            long targetPid = Long.parseLong(pid.trim());
            if (targetPid <= 0) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("PID must be a positive integer: " + pid);
        }
        int duration = Math.max(2, durationSeconds);
        long startedAtMillis = System.currentTimeMillis();

        logger.info("PidLeakChecker", "Attaching to Java PID " + pid + "...");
        VirtualMachine vm = VirtualMachine.attach(pid);
        JMXConnector connector = null;

        try {
            String jmxAddress = vm.startLocalManagementAgent();
            if (jmxAddress == null || jmxAddress.isBlank()) {
                jmxAddress = vm.getAgentProperties()
                        .getProperty("com.sun.management.jmxremote.localConnectorAddress");
            }
            if (jmxAddress == null || jmxAddress.isBlank()) {
                throw new IllegalStateException("Could not obtain local JMX connector for PID " + pid);
            }

            JMXServiceURL url = new JMXServiceURL(jmxAddress);
            try {
                connector = JMXConnectorFactory.connect(url);
            } catch (IOException e) {
                throw new IOException(
                        "Could not connect to the target JVM's local JMX endpoint. The target may advertise "
                                + "an unreachable RMI hostname or require JMX authentication/TLS: " + e.getMessage(),
                        e);
            }
            MBeanServerConnection mbsc = connector.getMBeanServerConnection();

            MemoryMXBean remoteMem = ManagementFactory.newPlatformMXBeanProxy(
                    mbsc, ManagementFactory.MEMORY_MXBEAN_NAME, MemoryMXBean.class);

            List<GarbageCollectorMXBean> remoteGcs = new ArrayList<>();
            for (ObjectName name : mbsc.queryNames(
                    new ObjectName(ManagementFactory.GARBAGE_COLLECTOR_MXBEAN_DOMAIN_TYPE + ",*"), null)) {
                remoteGcs.add(ManagementFactory.newPlatformMXBeanProxy(
                        mbsc, name.getCanonicalName(), GarbageCollectorMXBean.class));
            }

            // T1 baseline
            MemoryUsage t1Heap = remoteMem.getHeapMemoryUsage();
            long t1GcCount = sumGcCount(remoteGcs);
            Map<String, ClassHistEntry> histT1 = captureClassHistogram(mbsc);
            List<HeapSample> heapSamples = new ArrayList<>();
            heapSamples.add(new HeapSample(System.currentTimeMillis(), t1Heap.getUsed()));

            logger.info("PidLeakChecker", String.format(Locale.US,
                    "PID %s baseline T1: heap=%.2f MB, GC=%d cycles. Sampling for %ds...",
                    pid, t1Heap.getUsed() / (1024.0 * 1024.0), t1GcCount, duration));

            int steps = Math.max(2, duration);
            for (int i = 0; i < steps; i++) {
                Thread.sleep(1000L);
                MemoryUsage sample = remoteMem.getHeapMemoryUsage();
                heapSamples.add(new HeapSample(System.currentTimeMillis(), sample.getUsed()));
            }

            // Trigger GC on target JVM if supported, then take T2 snapshot
            try {
                remoteMem.gc();
                Thread.sleep(250L);
            } catch (Exception ignored) {
                // Target may restrict gc(); continue with current state
            }

            MemoryUsage t2Heap = remoteMem.getHeapMemoryUsage();
            heapSamples.add(new HeapSample(System.currentTimeMillis(), t2Heap.getUsed()));
            long t2GcCount = sumGcCount(remoteGcs);
            Map<String, ClassHistEntry> histT2 = captureClassHistogram(mbsc);

            long maxBytes = t2Heap.getMax() > 0 ? t2Heap.getMax() : t2Heap.getCommitted();
            double usagePct = maxBytes > 0 ? (t2Heap.getUsed() * 100.0) / maxBytes : 0.0;
            long heapDeltaBytes = t2Heap.getUsed() - t1Heap.getUsed();
            double growthRateKbPerSec = (heapDeltaBytes / 1024.0) / duration;

            List<ClassGrowth> growingClasses = computeGrowingClasses(histT1, histT2);

            boolean significantHeapGrowth = heapDeltaBytes > 512L * 1024L && growthRateKbPerSec > 50.0;
            boolean highHeapPressure = usagePct >= heapThresholdPercent;
            boolean sustainedClassGrowth = !growingClasses.isEmpty()
                    && growingClasses.get(0).deltaBytes > 256L * 1024L
                    && growingClasses.get(0).deltaInstances >= 50;

            boolean leaking = significantHeapGrowth || highHeapPressure || sustainedClassGrowth;
            String verdict = leaking ? "LEAKING" : "SAFE";

            StringBuilder reason = new StringBuilder();
            if (leaking) {
                if (significantHeapGrowth) {
                    reason.append(String.format(Locale.US,
                            "Post-GC heap grew by %+.2f KB (%.1f KB/s). ",
                            heapDeltaBytes / 1024.0, growthRateKbPerSec));
                }
                if (highHeapPressure) {
                    reason.append(String.format(Locale.US,
                            "Heap usage %.1f%% exceeded threshold %.1f%%. ",
                            usagePct, heapThresholdPercent));
                }
                if (sustainedClassGrowth) {
                    ClassGrowth top = growingClasses.get(0);
                    reason.append(String.format(Locale.US,
                            "Top growing class '%s' gained +%d instances (+%.2f KB) after GC.",
                            top.className, top.deltaInstances, top.deltaBytes / 1024.0));
                }
            } else {
                reason.append(String.format(Locale.US,
                        "Heap is stable after GC (delta %+.2f KB, usage %.1f%%, no runaway class growth).",
                        heapDeltaBytes / 1024.0, usagePct));
            }

            logger.info("PidLeakChecker", "PID " + pid + " Verdict: " + verdict + " — " + reason);

            long completedAtMillis = System.currentTimeMillis();
            return new PidCheckResult(
                    pid,
                    verdict,
                    leaking,
                    reason.toString().trim(),
                    t1Heap.getUsed(),
                    t2Heap.getUsed(),
                    maxBytes,
                    usagePct,
                    heapDeltaBytes,
                    growthRateKbPerSec,
                    t1GcCount,
                    t2GcCount,
                    heapSamples,
                    growingClasses,
                    startedAtMillis,
                    completedAtMillis
            );
        } finally {
            if (connector != null) {
                try {
                    connector.close();
                } catch (Exception ignored) {
                }
            }
            try {
                vm.detach();
            } catch (Exception ignored) {
            }
        }
    }

    private static long sumGcCount(List<GarbageCollectorMXBean> gcs) {
        long total = 0L;
        for (GarbageCollectorMXBean gc : gcs) {
            long c = gc.getCollectionCount();
            if (c > 0) {
                total += c;
            }
        }
        return total;
    }

    private static Map<String, ClassHistEntry> captureClassHistogram(MBeanServerConnection mbsc) {
        Map<String, ClassHistEntry> map = new LinkedHashMap<>();
        try {
            ObjectName dcmd = new ObjectName("com.sun.management:type=DiagnosticCommand");
            Object result = mbsc.invoke(
                    dcmd,
                    "gcClassHistogram",
                    new Object[]{new String[0]},
                    new String[]{"[Ljava.lang.String;"}
            );
            if (result instanceof String text) {
                for (String line : text.split("\\R")) {
                    Matcher m = HISTOGRAM_LINE.matcher(line);
                    if (m.matches()) {
                        long instances = Long.parseLong(m.group(1));
                        long bytes = Long.parseLong(m.group(2));
                        String className = cleanClassName(m.group(3));
                        map.merge(className, new ClassHistEntry(className, instances, bytes),
                                (a, b) -> new ClassHistEntry(a.className, a.instances + b.instances, a.bytes + b.bytes));
                    }
                }
            }
        } catch (Exception ignored) {
            // DiagnosticCommand may be unavailable on non-HotSpot JVMs
        }
        return map;
    }

    private static String cleanClassName(String raw) {
        int moduleIdx = raw.indexOf(" (");
        return moduleIdx > 0 ? raw.substring(0, moduleIdx).trim() : raw.trim();
    }

    private static List<ClassGrowth> computeGrowingClasses(
            Map<String, ClassHistEntry> t1,
            Map<String, ClassHistEntry> t2) {
        List<ClassGrowth> list = new ArrayList<>();
        for (Map.Entry<String, ClassHistEntry> e : t2.entrySet()) {
            String cls = e.getKey();
            ClassHistEntry after = e.getValue();
            ClassHistEntry before = t1.get(cls);
            long prevInst = before != null ? before.instances : 0L;
            long prevBytes = before != null ? before.bytes : 0L;
            long dInst = after.instances - prevInst;
            long dBytes = after.bytes - prevBytes;
            if (dInst > 0 && dBytes > 0) {
                list.add(new ClassGrowth(cls, prevInst, after.instances, dInst, dBytes));
            }
        }
        list.sort(Comparator.comparingLong((ClassGrowth g) -> g.deltaBytes).reversed());
        return list.size() > 15 ? list.subList(0, 15) : list;
    }

    private static final class ClassHistEntry {
        final String className;
        final long instances;
        final long bytes;

        ClassHistEntry(String className, long instances, long bytes) {
            this.className = className;
            this.instances = instances;
            this.bytes = bytes;
        }
    }

    /** Descriptor for a locally running Java process. */
    public static final class JavaProcessInfo {
        private final String pid;
        private final String displayName;

        public JavaProcessInfo(String pid, String displayName) {
            this.pid = pid;
            this.displayName = displayName;
        }

        public String getPid() {
            return pid;
        }

        public String getDisplayName() {
            return displayName;
        }

        @Override
        public String toString() {
            return pid + " - " + displayName;
        }
    }

    /** Per-class growth between T1 and T2 in the target PID. */
    public static final class ClassGrowth {
        private final String className;
        private final long beforeInstances;
        private final long afterInstances;
        private final long deltaInstances;
        private final long deltaBytes;

        public ClassGrowth(
                String className,
                long beforeInstances,
                long afterInstances,
                long deltaInstances,
                long deltaBytes) {
            this.className = className;
            this.beforeInstances = beforeInstances;
            this.afterInstances = afterInstances;
            this.deltaInstances = deltaInstances;
            this.deltaBytes = deltaBytes;
        }

        public String getClassName() {
            return className;
        }

        public long getBeforeInstances() {
            return beforeInstances;
        }

        public long getAfterInstances() {
            return afterInstances;
        }

        public long getDeltaInstances() {
            return deltaInstances;
        }

        public long getDeltaBytes() {
            return deltaBytes;
        }
    }

    /** One timestamped heap reading from a PID observation window. */
    public static final class HeapSample {
        private final long capturedAtMillis;
        private final long heapUsedBytes;

        public HeapSample(long capturedAtMillis, long heapUsedBytes) {
            this.capturedAtMillis = capturedAtMillis;
            this.heapUsedBytes = heapUsedBytes;
        }

        public long getCapturedAtMillis() {
            return capturedAtMillis;
        }

        public long getHeapUsedBytes() {
            return heapUsedBytes;
        }
    }

    /** Result of checking a target Java PID for memory leaks. */
    public static final class PidCheckResult {
        private final String pid;
        private final String verdict;
        private final boolean leaking;
        private final String reason;
        private final long t1HeapBytes;
        private final long t2HeapBytes;
        private final long maxHeapBytes;
        private final double heapUsagePercent;
        private final long heapDeltaBytes;
        private final double growthRateKbPerSec;
        private final long t1GcCount;
        private final long t2GcCount;
        private final List<HeapSample> heapSamples;
        private final List<ClassGrowth> growingClasses;
        private final long startedAtMillis;
        private final long completedAtMillis;

        public PidCheckResult(
                String pid,
                String verdict,
                boolean leaking,
                String reason,
                long t1HeapBytes,
                long t2HeapBytes,
                long maxHeapBytes,
                double heapUsagePercent,
                long heapDeltaBytes,
                double growthRateKbPerSec,
                long t1GcCount,
                long t2GcCount,
                List<HeapSample> heapSamples,
                List<ClassGrowth> growingClasses,
                long startedAtMillis,
                long completedAtMillis) {
            this.pid = pid;
            this.verdict = verdict;
            this.leaking = leaking;
            this.reason = reason;
            this.t1HeapBytes = t1HeapBytes;
            this.t2HeapBytes = t2HeapBytes;
            this.maxHeapBytes = maxHeapBytes;
            this.heapUsagePercent = heapUsagePercent;
            this.heapDeltaBytes = heapDeltaBytes;
            this.growthRateKbPerSec = growthRateKbPerSec;
            this.t1GcCount = t1GcCount;
            this.t2GcCount = t2GcCount;
            this.heapSamples = List.copyOf(heapSamples);
            this.growingClasses = List.copyOf(growingClasses);
            this.startedAtMillis = startedAtMillis;
            this.completedAtMillis = completedAtMillis;
        }

        public String getPid() {
            return pid;
        }

        public String getVerdict() {
            return verdict;
        }

        public boolean isLeaking() {
            return leaking;
        }

        public String getReason() {
            return reason;
        }

        public long getT1HeapBytes() {
            return t1HeapBytes;
        }

        public long getT2HeapBytes() {
            return t2HeapBytes;
        }

        public long getMaxHeapBytes() {
            return maxHeapBytes;
        }

        public double getHeapUsagePercent() {
            return heapUsagePercent;
        }

        public long getHeapDeltaBytes() {
            return heapDeltaBytes;
        }

        public double getGrowthRateKbPerSec() {
            return growthRateKbPerSec;
        }

        public long getT1GcCount() {
            return t1GcCount;
        }

        public long getT2GcCount() {
            return t2GcCount;
        }

        public List<HeapSample> getHeapSamples() {
            return heapSamples;
        }

        public List<Double> getHeapSamplesMb() {
            List<Double> samples = new ArrayList<>(heapSamples.size());
            for (HeapSample sample : heapSamples) {
                samples.add(sample.getHeapUsedBytes() / (1024.0 * 1024.0));
            }
            return Collections.unmodifiableList(samples);
        }

        public List<ClassGrowth> getGrowingClasses() {
            return growingClasses;
        }

        public long getStartedAtMillis() {
            return startedAtMillis;
        }

        public long getCompletedAtMillis() {
            return completedAtMillis;
        }
    }
}
