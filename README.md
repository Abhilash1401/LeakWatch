# 🔍 LeakWatch

### Memory Leak Detection and Analysis Tool for Java

LeakWatch is a beginner-friendly Java-based diagnostic tool that monitors a running Java application and analyzes its memory behavior to identify **potential memory leak patterns**.

The project focuses on:

- Memory usage monitoring
- Memory allocation growth patterns
- Garbage Collection (GC) activity
- Suspicious memory retention
- Potential memory leak detection
- Automatic process stopping when a suspicious leak pattern is detected
- Final memory analysis reports

---

## 📌 Project Overview

A Java application may continuously allocate objects and keep references to them even when they are no longer needed. When unused objects cannot be garbage collected, memory usage may continue growing.

LeakWatch monitors a target Java program as a separate process and analyzes its memory behavior.

### Basic Workflow

```text
Select Java Program
        ↓
Compile Program
        ↓
Run Program
        ↓
Monitor Process Memory
        ↓
Observe GC Activity
        ↓
Analyze Memory Trend
        ↓
Check Memory Recovery
        ↓
Potential Leak?
   ↙              ↘
 YES               NO
 ↓                  ↓
Stop Process      Program Completes
 ↓                  ↓
Generate Report ←──┘
```

---

## ✨ Features

- 📂 Select any Java source file (`.java`)
- ⚙️ Automatically compile the selected Java program
- ▶️ Run the target program as a separate process
- 📊 Monitor target process memory usage
- ♻️ Observe Java Garbage Collection activity
- 📈 Analyze continuous memory growth
- 🔎 Detect suspicious memory retention patterns
- ⚠️ Report a **Potential Memory Leak**
- 🛑 Stop the target process when a suspicious leak pattern is detected
- 📄 Generate a detailed console report
- 🪟 Windows memory monitoring using PowerShell
- 🐧 Linux/macOS memory monitoring using `ps`

---

## 🧠 How LeakWatch Detects a Potential Leak

LeakWatch does not simply assume that high memory usage means a memory leak.

It uses a basic heuristic based on multiple factors:

```text
Significant Memory Growth
            +
Continuous Upward Memory Trend
            +
Garbage Collection Activity Observed
            +
No Meaningful Memory Recovery
            ↓
Potential Memory Leak Pattern
```

This is a beginner-level diagnostic approach.

> **Important:** LeakWatch reports a *potential* memory leak pattern. It does not perform professional heap-dump or object-reference analysis.

---

## 📁 Project Structure

```text
LeakWatch/
│
├── Main.java
├── Header.java
├── FileSelector.java
├── JavaRunner.java
├── MemoryMonitor.java
├── MemorySample.java
├── MemoryUtils.java
├── GCMonitor.java
├── LeakAnalyzer.java
├── AnalysisResult.java
├── Report.java
└── README.md
```

---

## 🧩 File Description

| File | Purpose |
|---|---|
| `Main.java` | Controls the complete LeakWatch workflow |
| `Header.java` | Displays the LeakWatch header |
| `FileSelector.java` | Allows the user to select a `.java` file |
| `JavaRunner.java` | Compiles and runs the target Java program |
| `MemoryMonitor.java` | Monitors memory usage of the target process |
| `MemorySample.java` | Stores individual memory monitoring samples |
| `MemoryUtils.java` | Converts memory bytes into readable MB format |
| `GCMonitor.java` | Detects Garbage Collection activity |
| `LeakAnalyzer.java` | Analyzes memory patterns for potential leaks |
| `AnalysisResult.java` | Stores the final analysis result |
| `Report.java` | Generates the final memory analysis report |

---

## 💻 Requirements

- Java JDK 11 or newer
- Windows, Linux, or macOS
- Terminal / Command Prompt

Check Java installation:

```bash
java -version
javac -version
```

---

# 🚀 How to Run

## 1. Clone the Repository

```bash
git clone https://github.com/Abhilash1401/LeakWatch.git
```

Move into the project folder:

```bash
cd LeakWatch
```

---

## 2. Compile the Project

```bash
javac *.java
```

---

## 3. Run LeakWatch

```bash
java Main
```

---

# 📊 Sample Output

```text
==================================================
                 LEAKWATCH
       Memory Leak Detection & Analysis Tool
==================================================

Selected File : TestLeak.java

[1] COMPILING...
Compilation Completed

[2] STARTING TARGET APPLICATION...
Application Started

[3] MEMORY & GC MONITORING STARTED...

Memory Usage : 35.20 MB
Memory Usage : 45.80 MB
Memory Usage : 56.40 MB
Memory Usage : 67.10 MB   [GC activity detected]

⚠ POTENTIAL MEMORY LEAK PATTERN DETECTED

Stopping target process...

[4] GENERATING FINAL REPORT...

==================================================
              LEAKWATCH FINAL REPORT
==================================================

Application        : TestLeak.java
Samples Collected  : 6
GC Events Observed : 1
Initial Memory     : 35.20 MB
Final Memory       : 67.10 MB
Peak Memory        : 67.10 MB
Memory Trend       : Continuously Increasing
GC Behavior        : GC Activity Observed
Memory Recovery    : No Significant Recovery Observed
Leak Status        : POTENTIAL MEMORY LEAK
Process Action     : Stopped by LeakWatch
==================================================
```

---

# 🏗️ Architecture

```text
                    ┌───────────────┐
                    │     Main      │
                    └───────┬───────┘
                            │
                            ▼
                    ┌───────────────┐
                    │ FileSelector  │
                    └───────┬───────┘
                            │
                            ▼
                    ┌───────────────┐
                    │  JavaRunner   │
                    └───────┬───────┘
                            │
                            ▼
                    ┌───────────────┐
                    │ Target Java   │
                    │   Process     │
                    └───────┬───────┘
                            │
              ┌─────────────┴─────────────┐
              ▼                           ▼
     ┌────────────────┐          ┌────────────────┐
     │ MemoryMonitor  │          │   GCMonitor    │
     └────────┬───────┘          └────────┬───────┘
              └─────────────┬─────────────┘
                            ▼
                    ┌───────────────┐
                    │ LeakAnalyzer  │
                    └───────┬───────┘
                            ▼
                    ┌───────────────┐
                    │    Report     │
                    └───────────────┘
```

---

# 🔬 Detection Logic

LeakWatch uses the following simplified analysis logic:

```text
Collect Memory Samples
        ↓
Check Memory Growth
        ↓
Is Growth Significant?
        ↓
Check Continuous Upward Trend
        ↓
Observe Garbage Collection
        ↓
Did Memory Recover?
        │
   ┌────┴────┐
   │         │
  YES        NO
   │         │
Normal    Potential
Behavior    Leak
```

The detection is based on a **heuristic**, making it suitable for educational and beginner-level Java diagnostics.

---

# 🛠️ Technologies Used

- Java
- Java Process API
- ProcessBuilder
- Java Swing (`JFileChooser`)
- Java Garbage Collection Logging
- Windows PowerShell
- Linux/macOS `ps` command

---

# 🎯 Educational Concepts Covered

This project demonstrates:

- Java Memory Management
- Heap Memory Concepts
- Garbage Collection
- Process Monitoring
- Java ProcessBuilder
- File Selection using Swing
- Memory Allocation Patterns
- Object Retention
- Basic Performance Analysis
- Cross-platform Process Monitoring

---

# ⚠️ Limitations

LeakWatch is an educational prototype and has some limitations:

- It does not inspect individual objects directly.
- It does not create or analyze heap dumps.
- It does not identify the exact line of code causing a memory leak.
- It may not detect every type of memory leak.
- Results are based on memory behavior heuristics.
- Short-running programs may not provide enough samples for analysis.

For advanced production-level analysis, tools such as JVM heap dump analyzers and profilers would be required.

---

# 🔮 Future Improvements

Possible future enhancements:

- Heap dump analysis
- Object-level retention analysis
- Memory usage graphs
- Real-time GUI dashboard
- CSV/PDF report generation
- Configurable detection thresholds
- Historical memory analysis
- JVM thread monitoring
- Automatic heap dump capture

---

# 👨‍💻 Author

**Abhilash**

Java PBL Project  
**LeakWatch — Memory Leak Detection and Analysis Tool**

---

## ⭐ Project Goal

The goal of LeakWatch is to provide a simple educational tool that helps demonstrate how Java application memory can be monitored and how suspicious memory growth patterns can be analyzed to identify potential memory leaks.
