# LeakWatch — Pure Java Memory Leak Detection & Analysis Tool

The Swing dashboard direction follows the [unslop](https://github.com/heydamir/unslop)
design skill by Damir Sokolovsky, licensed under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

**LeakWatch** is a 100% pure Java (JDK 17+ / 21 compatible) memory leak detection and retention analysis tool built using standard Java monitoring, management, reference, and instrumentation APIs (`java.lang.management`, `WeakReference`, `PhantomReference`, `ReferenceQueue`, `WeakHashMap`, `StackWalker`, and optional `java.lang.instrument`).

## Architecture & Packages

- `com.leakwatch.config` — `LeakWatchConfig` (CLI parsing, parameter validation) and `LeakWatchLogger` (console + timestamped `.log` file).
- `com.leakwatch.tracker` — `AllocationTracker`, `TrackedObject`, `HeapMonitor`, and `StackTraceCapture` (non-retaining `WeakReference` + `PhantomReference` + `ReferenceQueue` tracking).
- `com.leakwatch.agent` — `LeakWatchAgent` (optional `-javaagent` support via `premain`/`agentmain` and `Instrumentation.getObjectSize`).
- `com.leakwatch.analyzer` — `RetentionAnalyzer`, `RetentionMetrics`, `LeakSuspect`, and `LeakSeverity` (cross-GC survival analysis, T1→T2 heap growth, collection growth inspection).
- `com.leakwatch.report` — `ReportGenerator` (console summary, timestamped `.txt` report, and pure-Java `.json` report).
- `com.leakwatch.demo` — `SimulatedWorkload` (normal GC-collected objects + unbounded cache leak + lingering listener leak) and `LeakWatchSelfTest`.
- `com.leakwatch.ui` — `LeakWatchGui` (pure-Java Swing dashboard with live heap chart, suspect inspector, collection growth table, and report export).
- `com.leakwatch.LeakWatchMain` — Main CLI entrypoint with background sampling and shutdown hook cleanup.

## Compile & Run (Pure JDK Tools)

From the `leakwatch` directory:

### 1. Compile
```text
javac -d out src/com/leakwatch/config/*.java src/com/leakwatch/agent/*.java src/com/leakwatch/tracker/*.java src/com/leakwatch/analyzer/*.java src/com/leakwatch/report/*.java src/com/leakwatch/demo/*.java src/com/leakwatch/ui/*.java src/com/leakwatch/*.java
```

### 2. Launch Pure-Java Swing GUI Dashboard
```text
java -cp out com.leakwatch.LeakWatchMain --mode=GUI
```

### 3. Run Built-in Demo (CLI Mode)
```text
java -cp out com.leakwatch.LeakWatchMain --mode=DEMO
```

### 3. Run Pure-Java Self-Test Verification
```text
java -cp out com.leakwatch.LeakWatchMain --mode=VERIFY
```

### 4. Optional: Package & Run with `-javaagent`
```text
jar cfm leakwatch.jar MANIFEST.MF -C out .
java -javaagent:leakwatch.jar -jar leakwatch.jar --mode=DEMO
```

### 5. CLI Options
- `--mode=<DEMO|VERIFY|MONITOR>` (default: `DEMO`)
- `--interval=<ms>` (default: `400`)
- `--age-threshold=<ms>` (default: `800`)
- `--gc-threshold=<count>` (default: `2`)
- `--heap-threshold=<percent>` (default: `70.0`)
- `--alloc-threshold-mb=<MB>` (default: `4`)
- `--suspect-instances=<count>` (default: `10`)
- `--stack-depth=<frames>` (default: `12`)
- `--output=<path>` (default: `leakwatch-reports`)
- `--demo-cycles=<count>` (default: `8`)
- `--trigger-gc=<true|false>` (default: `true`)
- `--help`

## Standalone PID Test Workloads

The two examples in `examples/` are intentionally outside the LeakWatch source tree.
Compile them into the same output directory as LeakWatch:

```text
javac -d out examples/LeakableApp.java examples/NonLeakableApp.java
```

Run each workload in a separate terminal. The leakable example retains payloads
until its configurable cap (64 MB by default); the non-leakable example creates
the same size batches but releases them after each iteration:

```text
java -cp out LeakableApp
java -cp out NonLeakableApp
```

Optionally set the leakable example's cap from 1 to 1024 MB:

```text
java -cp out LeakableApp 32
```

Open the LeakWatch GUI and select the printed PID in the **Check Java PID** tab,
or run `java -jar LeakWatch.jar --pid=<PID> --pid-duration=5`. Attach checks may
require LeakWatch and the target JVM to run as the same user and use a compatible
JDK. Stop either workload with Ctrl+C.
