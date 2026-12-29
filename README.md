# LeakWatch — Pure Java Memory Leak Detection & Analysis Tool

The Swing dashboard direction follows the [unslop](https://github.com/heydamir/unslop)
design skill by Damir Sokolovsky, licensed under
[CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).

**LeakWatch** is a Java 17+ memory leak detection and retention analysis tool built using standard Java monitoring, management, reference, and instrumentation APIs (`java.lang.management`, `WeakReference`, `PhantomReference`, `ReferenceQueue`, `WeakHashMap`, `StackWalker`, and optional `java.lang.instrument`). MySQL/MariaDB PID-result persistence uses MariaDB Connector/J 4.0.0 (LGPL-2.1-or-later).

## Architecture & Packages

- `com.leakwatch.config` — `LeakWatchConfig` (CLI parsing, parameter validation) and `LeakWatchLogger` (console + timestamped `.log` file).
- `com.leakwatch.tracker` — `AllocationTracker`, `TrackedObject`, `HeapMonitor`, and `StackTraceCapture` (non-retaining `WeakReference` + `PhantomReference` + `ReferenceQueue` tracking).
- `com.leakwatch.agent` — `LeakWatchAgent` (optional `-javaagent` support via `premain`/`agentmain` and `Instrumentation.getObjectSize`).
- `com.leakwatch.analyzer` — `RetentionAnalyzer`, `RetentionMetrics`, `LeakSuspect`, and `LeakSeverity` (cross-GC survival analysis, T1→T2 heap growth, collection growth inspection).
- `com.leakwatch.report` — `ReportGenerator` (console summary, timestamped `.txt` report, and pure-Java `.json` report).
- `com.leakwatch.database` — MySQL/MariaDB connection configuration, confirmation-based database/schema setup, and transactional PID-check persistence.
- `com.leakwatch.demo` — `SimulatedWorkload` (normal GC-collected objects + unbounded cache leak + lingering listener leak) and `LeakWatchSelfTest`.
- `com.leakwatch.ui` — `LeakWatchGui` (pure-Java Swing dashboard with live heap chart, suspect inspector, collection growth table, and report export).
- `com.leakwatch.LeakWatchMain` — Main CLI entrypoint with background sampling and shutdown hook cleanup.

## Compile & Run

From the `leakwatch` directory:

### 1. Build the runnable JAR
```text
mvn clean package
```

The shaded JAR includes the JDBC driver and agent manifest:
`target/LeakWatch.jar`.

On Windows, double-click `Start-LeakWatch.bat` in the project folder to launch
the GUI using the included `LeakWatch.jar`. Java 17 or newer must be installed.

### 2. Launch Pure-Java Swing GUI Dashboard
```text
java -jar target/LeakWatch.jar --mode=GUI
```

### 3. Run Built-in Demo (CLI Mode)
```text
java -jar target/LeakWatch.jar --mode=DEMO
```

### 3. Run Pure-Java Self-Test Verification
```text
java -jar target/LeakWatch.jar --mode=VERIFY
```

### 4. Optional: Package & Run with `-javaagent`
```text
java -javaagent:target/LeakWatch.jar -jar target/LeakWatch.jar --mode=DEMO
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

## Database Connection and PID Check History

1. Open the **Database** tab in the GUI and enter the MySQL/MariaDB host, port,
   database name, username, and password. Passwords are held only in memory for
   the current app session and are not written to logs or configuration files.
2. Keep **Require verified TLS** enabled for remote servers. Disable it only for a
   trusted local development server that has no trusted TLS certificate.
3. Click **Connect and prepare schema**. An existing database is reused. If the
   requested database is missing, LeakWatch asks before creating it. LeakWatch
   separately asks before creating any missing tables; existing tables and rows
   are not replaced.
4. Open **Check Java PID**, select a running Java process, and run the check.
   Successful checks are stored automatically when the database is connected.
   The Database tab displays recent checks.

LeakWatch creates these tables only after confirmation:

- `leakwatch_pid_checks` — PID, verdict, observation interval, heap/GC summary, and reason.
- `leakwatch_heap_samples` — timestamped heap samples for each check.
- `leakwatch_class_growth` — class histogram growth between the before/after samples.

The PID Attach API does not provide external-object allocation stack traces or
allocation/free interception; the stored PID records therefore contain heap
samples and class growth rather than those flowchart stages.
