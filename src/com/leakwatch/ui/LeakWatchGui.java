package com.leakwatch.ui;

import com.leakwatch.agent.LeakWatchAgent;
import com.leakwatch.analyzer.LeakSuspect;
import com.leakwatch.analyzer.RetentionAnalyzer;
import com.leakwatch.analyzer.RetentionMetrics;
import com.leakwatch.config.LeakWatchConfig;
import com.leakwatch.config.LeakWatchLogger;
import com.leakwatch.demo.SimulatedWorkload;
import com.leakwatch.report.ReportGenerator;
import com.leakwatch.tracker.AllocationTracker;
import com.leakwatch.tracker.HeapMonitor;
import com.leakwatch.tracker.PidLeakChecker;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.table.DefaultTableModel;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java Swing GUI dashboard for LeakWatch.
 * <p>
 * Provides real-time heap usage visualization, interactive configuration controls,
 * simulated workload execution, cross-GC leak suspect inspection with stack traces,
 * monitored collection growth tables, live logs, and one-click report export.
 */
public final class LeakWatchGui extends JFrame {

    private static final Color BG_DARK = new Color(24, 28, 36);
    private static final Color PANEL_DARK = new Color(33, 38, 48);
    private static final Color ACCENT_BLUE = new Color(77, 154, 255);
    private static final Color ACCENT_GREEN = new Color(72, 199, 142);
    private static final Color ACCENT_RED = new Color(241, 70, 104);
    private static final Color TEXT_LIGHT = new Color(230, 234, 240);
    private static final Color TEXT_MUTED = new Color(156, 166, 184);

    private LeakWatchConfig config;
    private LeakWatchLogger logger;
    private HeapMonitor heapMonitor;
    private AllocationTracker tracker;
    private RetentionAnalyzer analyzer;
    private ReportGenerator reportGenerator;
    private volatile RetentionAnalyzer.AnalysisResult latestResult;

    // Top controls
    private JSpinner cyclesSpinner;
    private JSpinner intervalSpinner;
    private JSpinner ageThresholdSpinner;
    private JSpinner gcThresholdSpinner;
    private JButton runDemoButton;
    private JButton analyzeButton;
    private JButton exportButton;

    // KPI labels
    private JLabel heapKpiLabel;
    private JLabel gcKpiLabel;
    private JLabel trackedKpiLabel;
    private JLabel collectedKpiLabel;
    private JLabel suspectsKpiLabel;
    private JLabel statusLabel;

    // Chart & Tables
    private HeapChartPanel heapChartPanel;
    private DefaultTableModel suspectsModel;
    private JTable suspectsTable;
    private JTextArea suspectDetailArea;
    private DefaultTableModel classMetricsModel;
    private DefaultTableModel collectionsModel;
    private JTextArea logArea;

    // External PID Monitor tab
    private JComboBox<String> pidComboBox;
    private JSpinner pidDurationSpinner;
    private JButton refreshPidsButton;
    private JButton checkPidButton;
    private JLabel pidVerdictLabel;
    private JTextArea pidSummaryArea;
    private DefaultTableModel pidClassesModel;

    private Timer refreshTimer;
    private volatile boolean workloadRunning = false;

    private LeakWatchGui(LeakWatchConfig initialConfig) {
        super("LeakWatch - Memory Leak Detection & Analysis Tool");
        this.config = initialConfig;
        initEngine(initialConfig);
        initUi();
        startRefreshTimer();
    }

    /**
     * Launches the LeakWatch Swing GUI on the Event Dispatch Thread.
     *
     * @param config initial configuration
     */
    public static void launch(LeakWatchConfig config) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {
                // Fall back to default Swing LookAndFeel
            }
            LeakWatchGui gui = new LeakWatchGui(config);
            gui.setVisible(true);
        });
    }

    private void initEngine(LeakWatchConfig cfg) {
        try {
            if (logger != null) {
                logger.close();
            }
            this.logger = new LeakWatchLogger(cfg.getOutputDirectory());
            this.logger.setUiListener(line -> SwingUtilities.invokeLater(() -> appendLogLine(line)));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to initialize LeakWatchLogger", e);
        }

        this.heapMonitor = new HeapMonitor();
        this.tracker = new AllocationTracker(cfg, logger, heapMonitor);
        this.analyzer = new RetentionAnalyzer(cfg, logger, tracker, heapMonitor);
        this.reportGenerator = new ReportGenerator(cfg, logger);
        this.analyzer.recordSnapshot();

        logger.info("LeakWatchGui", "GUI initialized. Agent attached: " + LeakWatchAgent.isAgentAttached());
    }

    private void initUi() {
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setSize(1180, 760);
        setMinimumSize(new Dimension(960, 620));
        setLocationRelativeTo(null);
        getContentPane().setBackground(BG_DARK);
        setLayout(new BorderLayout(8, 8));

        add(buildTopPanel(), BorderLayout.NORTH);
        add(buildCenterPanel(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdownAndExit();
            }
        });
    }

    private JPanel buildTopPanel() {
        JPanel container = new JPanel(new BorderLayout(8, 8));
        container.setBackground(BG_DARK);
        container.setBorder(BorderFactory.createEmptyBorder(10, 10, 0, 10));

        // Toolbar
        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6));
        toolbar.setBackground(PANEL_DARK);
        toolbar.setBorder(BorderFactory.createLineBorder(new Color(50, 58, 72)));

        cyclesSpinner = new JSpinner(new SpinnerNumberModel(config.getDemoCycles(), 1, 100, 1));
        intervalSpinner = new JSpinner(new SpinnerNumberModel((int) config.getSamplingIntervalMs(), 50, 5000, 50));
        ageThresholdSpinner = new JSpinner(new SpinnerNumberModel((int) config.getObjectAgeThresholdMs(), 0, 60000, 100));
        gcThresholdSpinner = new JSpinner(new SpinnerNumberModel(config.getGcSurvivalThreshold(), 1, 50, 1));

        toolbar.add(styledLabel("Cycles:"));
        toolbar.add(cyclesSpinner);
        toolbar.add(styledLabel("Interval (ms):"));
        toolbar.add(intervalSpinner);
        toolbar.add(styledLabel("Age (ms):"));
        toolbar.add(ageThresholdSpinner);
        toolbar.add(styledLabel("GC Threshold:"));
        toolbar.add(gcThresholdSpinner);

        runDemoButton = styledButton("Run Demo Workload", ACCENT_BLUE);
        analyzeButton = styledButton("Trigger GC & Analyze", ACCENT_GREEN);
        exportButton = styledButton("Export Reports", new Color(138, 109, 255));

        runDemoButton.addActionListener(e -> onRunDemo());
        analyzeButton.addActionListener(e -> onAnalyzeAsync());
        exportButton.addActionListener(e -> onExportReports());

        toolbar.add(runDemoButton);
        toolbar.add(analyzeButton);
        toolbar.add(exportButton);

        // KPI Strip
        JPanel kpiGrid = new JPanel(new GridLayout(1, 5, 8, 8));
        kpiGrid.setBackground(BG_DARK);

        heapKpiLabel = createKpiValueLabel("-- MB");
        gcKpiLabel = createKpiValueLabel("0 cycles");
        trackedKpiLabel = createKpiValueLabel("0");
        collectedKpiLabel = createKpiValueLabel("0");
        suspectsKpiLabel = createKpiValueLabel("0");

        kpiGrid.add(createKpiCard("Heap Used", heapKpiLabel, ACCENT_BLUE));
        kpiGrid.add(createKpiCard("GC Activity", gcKpiLabel, TEXT_LIGHT));
        kpiGrid.add(createKpiCard("Tracked Objects", trackedKpiLabel, TEXT_LIGHT));
        kpiGrid.add(createKpiCard("GC Collected", collectedKpiLabel, ACCENT_GREEN));
        kpiGrid.add(createKpiCard("Leak Suspects", suspectsKpiLabel, ACCENT_RED));

        container.add(toolbar, BorderLayout.NORTH);
        container.add(kpiGrid, BorderLayout.SOUTH);
        return container;
    }

    private JSplitPane buildCenterPanel() {
        heapChartPanel = new HeapChartPanel();
        heapChartPanel.setPreferredSize(new Dimension(1100, 175));

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Check Java PID", buildPidMonitorTab());
        tabs.addTab("Leak Suspects", buildSuspectsTab());
        tabs.addTab("Class Retention", buildClassMetricsTab());
        tabs.addTab("Monitored Collections", buildCollectionsTab());
        tabs.addTab("Live Logs", buildLogsTab());

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, heapChartPanel, tabs);
        split.setDividerLocation(185);
        split.setResizeWeight(0.25);
        split.setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
        split.setBackground(BG_DARK);
        return split;
    }

    private JPanel buildPidMonitorTab() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBackground(BG_DARK);
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6));
        controls.setBackground(PANEL_DARK);
        controls.setBorder(BorderFactory.createLineBorder(new Color(50, 58, 72)));

        pidComboBox = new JComboBox<>();
        pidComboBox.setEditable(true);
        pidComboBox.setPreferredSize(new Dimension(380, 28));

        pidDurationSpinner = new JSpinner(new SpinnerNumberModel(5, 2, 60, 1));
        refreshPidsButton = styledButton("Refresh PIDs", new Color(75, 85, 105));
        checkPidButton = styledButton("Check PID (Leaking / Safe)", ACCENT_BLUE);
        JButton demoLeakingBtn = styledButton("Demo: Leaking", ACCENT_RED);
        JButton demoSafeBtn = styledButton("Demo: Safe", ACCENT_GREEN);

        refreshPidsButton.addActionListener(e -> refreshPidList());
        checkPidButton.addActionListener(e -> onCheckPid());
        demoLeakingBtn.addActionListener(e -> loadPidDemoData(true));
        demoSafeBtn.addActionListener(e -> loadPidDemoData(false));

        controls.add(styledLabel("Target Java PID:"));
        controls.add(pidComboBox);
        controls.add(styledLabel("Observe (sec):"));
        controls.add(pidDurationSpinner);
        controls.add(refreshPidsButton);
        controls.add(checkPidButton);
        controls.add(demoLeakingBtn);
        controls.add(demoSafeBtn);

        JPanel verdictBox = new JPanel(new BorderLayout(6, 6));
        verdictBox.setBackground(PANEL_DARK);
        verdictBox.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        pidVerdictLabel = new JLabel("VERDICT: Select or enter a running Java PID and click 'Check PID'");
        pidVerdictLabel.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
        pidVerdictLabel.setForeground(TEXT_LIGHT);

        pidSummaryArea = new JTextArea(4, 60);
        pidSummaryArea.setEditable(false);
        pidSummaryArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        pidSummaryArea.setBackground(new Color(18, 21, 28));
        pidSummaryArea.setForeground(TEXT_LIGHT);

        verdictBox.add(pidVerdictLabel, BorderLayout.NORTH);
        verdictBox.add(new JScrollPane(pidSummaryArea), BorderLayout.CENTER);

        pidClassesModel = new DefaultTableModel(
                new String[]{"Growing Class (Post-GC)", "Before", "After", "Delta Instances", "Delta KB"},
                0
        ) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable pidClassesTable = new JTable(pidClassesModel);
        pidClassesTable.setRowHeight(24);

        JPanel topStack = new JPanel(new BorderLayout(6, 6));
        topStack.setBackground(BG_DARK);
        topStack.add(controls, BorderLayout.NORTH);
        topStack.add(verdictBox, BorderLayout.CENTER);

        root.add(topStack, BorderLayout.NORTH);
        root.add(new JScrollPane(pidClassesTable), BorderLayout.CENTER);

        refreshPidList();
        loadPidDemoData(true);
        return root;
    }

    private void loadPidDemoData(boolean leaking) {
        if (leaking) {
            pidVerdictLabel.setText("[DEMO SAMPLE] PID 18420 VERDICT: LEAKING");
            pidVerdictLabel.setForeground(ACCENT_RED);
            pidSummaryArea.setText(
                    "Reason       : Post-GC heap grew by +2480.50 KB (496.1 KB/s). "
                            + "Top growing class 'com.example.cache.SessionCacheEntry' gained +1240 instances (+1984.00 KB) after GC.\n"
                            + "Heap T1 -> T2: 18.40 MB -> 20.82 MB (delta +2480.50 KB, 496.1 KB/s)\n"
                            + "Heap Usage   : 74.2% (max 28.00 MB)\n"
                            + "GC Cycles    : 14 -> 22  |  (Sample demo data — select a real PID above and click 'Check PID' to inspect a live process)");

            pidClassesModel.setRowCount(0);
            pidClassesModel.addRow(new Object[]{"com.example.cache.SessionCacheEntry", 320, 1560, "+1240", "+1984.00"});
            pidClassesModel.addRow(new Object[]{"[B (byte[])", 4100, 6820, "+2720", "+412.50"});
            pidClassesModel.addRow(new Object[]{"java.util.HashMap$Node", 1850, 3090, "+1240", "+38.75"});
            pidClassesModel.addRow(new Object[]{"com.example.events.UserListener", 45, 295, "+250", "+24.20"});
            pidClassesModel.addRow(new Object[]{"java.lang.String", 9200, 9980, "+780", "+21.05"});

            if (heapChartPanel != null) {
                double[] demoSamples = {18.4, 18.9, 19.3, 19.8, 20.2, 20.82};
                for (double s : demoSamples) {
                    heapChartPanel.addSample(s);
                }
            }
            if (statusLabel != null) {
                statusLabel.setText("Loaded DEMO LEAKING sample data in 'Check Java PID' tab.");
            }
        } else {
            pidVerdictLabel.setText("[DEMO SAMPLE] PID 24108 VERDICT: SAFE");
            pidVerdictLabel.setForeground(ACCENT_GREEN);
            pidSummaryArea.setText(
                    "Reason       : Heap is stable after GC (delta -142.30 KB, usage 12.4%, no runaway class growth).\n"
                            + "Heap T1 -> T2: 14.20 MB -> 14.06 MB (delta -142.30 KB, -28.5 KB/s)\n"
                            + "Heap Usage   : 12.4% (max 113.50 MB)\n"
                            + "GC Cycles    : 6 -> 8  |  (Sample demo data — select a real PID above and click 'Check PID' to inspect a live process)");

            pidClassesModel.setRowCount(0);
            pidClassesModel.addRow(new Object[]{"java.lang.String", 4120, 4128, "+8", "+0.19"});
            pidClassesModel.addRow(new Object[]{"java.util.concurrent.ConcurrentHashMap$Node", 310, 312, "+2", "+0.06"});

            if (heapChartPanel != null) {
                double[] demoSamples = {14.2, 15.1, 16.4, 14.8, 14.1, 14.06};
                for (double s : demoSamples) {
                    heapChartPanel.addSample(s);
                }
            }
            if (statusLabel != null) {
                statusLabel.setText("Loaded DEMO SAFE sample data in 'Check Java PID' tab.");
            }
        }
    }

    private void refreshPidList() {
        if (pidComboBox == null) {
            return;
        }
        pidComboBox.removeAllItems();
        for (PidLeakChecker.JavaProcessInfo p : PidLeakChecker.listJavaProcesses()) {
            pidComboBox.addItem(p.toString());
        }
    }

    private void onCheckPid() {
        Object selected = pidComboBox.getSelectedItem();
        if (selected == null || selected.toString().isBlank()) {
            JOptionPane.showMessageDialog(this, "Please select or enter a Java PID.", "Missing PID", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String raw = selected.toString().trim();
        int dash = raw.indexOf(" - ");
        String pid = dash > 0 ? raw.substring(0, dash).trim() : raw;
        int duration = (Integer) pidDurationSpinner.getValue();

        checkPidButton.setEnabled(false);
        pidVerdictLabel.setText("VERDICT: Checking PID " + pid + " for " + duration + "s...");
        pidVerdictLabel.setForeground(ACCENT_BLUE);
        statusLabel.setText("Attaching to PID " + pid + " and monitoring heap & GC...");

        Thread worker = new Thread(() -> {
            try {
                PidLeakChecker.PidCheckResult res = PidLeakChecker.checkPid(
                        pid, duration, config.getHeapUsageThresholdPercent(), logger);
                SwingUtilities.invokeLater(() -> {
                    pidVerdictLabel.setText("PID " + res.getPid() + " VERDICT: " + res.getVerdict());
                    pidVerdictLabel.setForeground(res.isLeaking() ? ACCENT_RED : ACCENT_GREEN);
                    pidSummaryArea.setText(String.format(Locale.US,
                            "Reason       : %s%n"
                                    + "Heap T1 -> T2: %.2f MB -> %.2f MB (delta %+.2f KB, %.1f KB/s)%n"
                                    + "Heap Usage   : %.1f%% (max %.2f MB)%n"
                                    + "GC Cycles    : %d -> %d",
                            res.getReason(),
                            res.getT1HeapBytes() / (1024.0 * 1024.0),
                            res.getT2HeapBytes() / (1024.0 * 1024.0),
                            res.getHeapDeltaBytes() / 1024.0,
                            res.getGrowthRateKbPerSec(),
                            res.getHeapUsagePercent(),
                            res.getMaxHeapBytes() / (1024.0 * 1024.0),
                            res.getT1GcCount(),
                            res.getT2GcCount()));

                    pidClassesModel.setRowCount(0);
                    for (PidLeakChecker.ClassGrowth cg : res.getGrowingClasses()) {
                        pidClassesModel.addRow(new Object[]{
                                cg.getClassName(),
                                cg.getBeforeInstances(),
                                cg.getAfterInstances(),
                                "+" + cg.getDeltaInstances(),
                                String.format(Locale.US, "+%.2f", cg.getDeltaBytes() / 1024.0)
                        });
                    }
                    for (double sample : res.getHeapSamplesMb()) {
                        heapChartPanel.addSample(sample);
                    }
                    statusLabel.setText("PID " + res.getPid() + " check complete: " + res.getVerdict());
                });
            } catch (Throwable t) {
                logger.error("LeakWatchGui", "PID check failed for PID " + pid, t);
                SwingUtilities.invokeLater(() -> {
                    pidVerdictLabel.setText("VERDICT: ERROR checking PID " + pid);
                    pidVerdictLabel.setForeground(ACCENT_RED);
                    pidSummaryArea.setText("Error: " + t.getMessage());
                    statusLabel.setText("PID check failed: " + t.getMessage());
                });
            } finally {
                SwingUtilities.invokeLater(() -> checkPidButton.setEnabled(true));
            }
        }, "leakwatch-pid-checker");
        worker.setDaemon(true);
        worker.start();
    }

    private JPanel buildSuspectsTab() {
        suspectsModel = new DefaultTableModel(
                new String[]{"Severity", "Class", "Score", "Alive / Total", "Survival %", "Retained KB", "Max GC"},
                0
        ) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        suspectsTable = new JTable(suspectsModel);
        suspectsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        suspectsTable.setRowHeight(24);

        suspectDetailArea = new JTextArea();
        suspectDetailArea.setEditable(false);
        suspectDetailArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        suspectDetailArea.setBackground(new Color(18, 21, 28));
        suspectDetailArea.setForeground(TEXT_LIGHT);
        suspectDetailArea.setText("Select a leak suspect row above to inspect its reason, allocation sites, and stack trace.");

        suspectsTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateSelectedSuspectDetail();
            }
        });

        JSplitPane split = new JSplitPane(
                JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(suspectsTable),
                new JScrollPane(suspectDetailArea)
        );
        split.setDividerLocation(180);
        split.setResizeWeight(0.5);

        JPanel panel = new JPanel(new BorderLayout());
        panel.add(split, BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildClassMetricsTab() {
        classMetricsModel = new DefaultTableModel(
                new String[]{"Class", "Allocated", "Alive", "Collected", "Survival %", "Retained KB", "Max Age (ms)", "Max GC"},
                0
        ) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(classMetricsModel);
        table.setRowHeight(24);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildCollectionsTab() {
        collectionsModel = new DefaultTableModel(
                new String[]{"Collection Name", "Alive", "Initial Size", "Current Size", "Peak Size", "Delta", "Status"},
                0
        ) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        JTable table = new JTable(collectionsModel);
        table.setRowHeight(24);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JScrollPane(table), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildLogsTab() {
        logArea = new JTextArea();
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        logArea.setBackground(new Color(18, 21, 28));
        logArea.setForeground(TEXT_LIGHT);
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(new JScrollPane(logArea), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildStatusBar() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setBackground(PANEL_DARK);
        bar.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));

        statusLabel = new JLabel("Ready | Output directory: " + config.getOutputDirectory().toAbsolutePath());
        statusLabel.setForeground(TEXT_MUTED);
        bar.add(statusLabel, BorderLayout.WEST);

        JLabel agentLabel = new JLabel("Agent: " + (LeakWatchAgent.isAgentAttached() ? "ATTACHED" : "IN-PROCESS"));
        agentLabel.setForeground(TEXT_MUTED);
        bar.add(agentLabel, BorderLayout.EAST);
        return bar;
    }

    private void startRefreshTimer() {
        refreshTimer = new Timer(400, e -> refreshLiveMetrics());
        refreshTimer.start();
    }

    private void refreshLiveMetrics() {
        try {
            tracker.refreshLifecycleState();
            HeapMonitor.HeapSnapshot snap = analyzer.recordSnapshot();

            heapKpiLabel.setText(String.format(Locale.US, "%.2f / %.0f MB",
                    snap.getHeapUsedBytes() / (1024.0 * 1024.0),
                    snap.getHeapMaxBytes() / (1024.0 * 1024.0)));
            gcKpiLabel.setText(snap.getTotalGcCount() + " (" + snap.getTotalGcTimeMillis() + " ms)");
            trackedKpiLabel.setText(String.valueOf(tracker.getTotalTrackedCount()));
            collectedKpiLabel.setText(String.valueOf(tracker.getTotalCollectedCount()));

            heapChartPanel.addSample(snap.getHeapUsedBytes() / (1024.0 * 1024.0));
        } catch (Throwable ignored) {
            // Keep UI responsive even if a sample fails
        }
    }

    private void onRunDemo() {
        if (workloadRunning) {
            return;
        }
        workloadRunning = true;
        runDemoButton.setEnabled(false);
        analyzeButton.setEnabled(false);
        statusLabel.setText("Running SimulatedWorkload...");

        config = buildConfigFromUi();
        initEngine(config);

        Thread worker = new Thread(() -> {
            try {
                SimulatedWorkload workload = new SimulatedWorkload(config, logger, tracker);
                workload.run();
                RetentionAnalyzer.AnalysisResult result = analyzer.analyze();
                SwingUtilities.invokeLater(() -> {
                    applyAnalysisResult(result);
                    statusLabel.setText("Demo workload finished. Found " + result.getSuspects().size() + " leak suspect(s).");
                });
            } catch (Throwable t) {
                logger.error("LeakWatchGui", "Error running demo workload", t);
                SwingUtilities.invokeLater(() -> statusLabel.setText("Error: " + t.getMessage()));
            } finally {
                workloadRunning = false;
                SwingUtilities.invokeLater(() -> {
                    runDemoButton.setEnabled(true);
                    analyzeButton.setEnabled(true);
                });
            }
        }, "leakwatch-gui-demo");
        worker.setDaemon(true);
        worker.start();
    }

    private void onAnalyzeAsync() {
        if (workloadRunning) {
            return;
        }
        analyzeButton.setEnabled(false);
        statusLabel.setText("Triggering diagnostic GC and analyzing retention...");

        Thread worker = new Thread(() -> {
            try {
                RetentionAnalyzer.AnalysisResult result = analyzer.analyze();
                SwingUtilities.invokeLater(() -> {
                    applyAnalysisResult(result);
                    statusLabel.setText("Analysis complete. Found " + result.getSuspects().size() + " leak suspect(s).");
                });
            } finally {
                SwingUtilities.invokeLater(() -> analyzeButton.setEnabled(true));
            }
        }, "leakwatch-gui-analyze");
        worker.setDaemon(true);
        worker.start();
    }

    private void onExportReports() {
        RetentionAnalyzer.AnalysisResult result = this.latestResult;
        if (result == null) {
            result = analyzer.analyze();
            applyAnalysisResult(result);
        }
        ReportGenerator.GeneratedReports generated = reportGenerator.generate(result, tracker);
        Path txt = generated.getTextReportPath();
        Path json = generated.getJsonReportPath();
        JOptionPane.showMessageDialog(
                this,
                "Reports exported:\n"
                        + (txt != null ? txt.toAbsolutePath() : "N/A") + "\n"
                        + (json != null ? json.toAbsolutePath() : "N/A"),
                "LeakWatch Reports Exported",
                JOptionPane.INFORMATION_MESSAGE
        );
    }

    private void applyAnalysisResult(RetentionAnalyzer.AnalysisResult result) {
        this.latestResult = result;
        suspectsKpiLabel.setText(String.valueOf(result.getSuspects().size()));

        suspectsModel.setRowCount(0);
        for (LeakSuspect s : result.getSuspects()) {
            RetentionMetrics m = s.getMetrics();
            suspectsModel.addRow(new Object[]{
                    s.getSeverity().name(),
                    m.getClassName(),
                    String.format(Locale.US, "%.1f", s.getSuspicionScore()),
                    m.getSurvivingCount() + " / " + m.getTotalAllocatedCount(),
                    String.format(Locale.US, "%.1f%%", m.getSurvivalRatePercent()),
                    String.format(Locale.US, "%.2f", m.getRetainedBytesEstimate() / 1024.0),
                    m.getMaxGcCyclesSurvived()
            });
        }
        if (suspectsModel.getRowCount() > 0) {
            suspectsTable.setRowSelectionInterval(0, 0);
        }

        classMetricsModel.setRowCount(0);
        for (RetentionMetrics m : result.getClassMetrics()) {
            classMetricsModel.addRow(new Object[]{
                    m.getClassName(),
                    m.getTotalAllocatedCount(),
                    m.getSurvivingCount(),
                    m.getCollectedCount(),
                    String.format(Locale.US, "%.1f%%", m.getSurvivalRatePercent()),
                    String.format(Locale.US, "%.2f", m.getRetainedBytesEstimate() / 1024.0),
                    m.getMaxAgeMillis(),
                    m.getMaxGcCyclesSurvived()
            });
        }

        collectionsModel.setRowCount(0);
        for (RetentionAnalyzer.CollectionGrowth cg : result.getCollectionGrowths()) {
            collectionsModel.addRow(new Object[]{
                    cg.getName(),
                    cg.isAlive(),
                    cg.getInitialSize(),
                    cg.getCurrentSize(),
                    cg.getPeakSize(),
                    String.format("%+d", cg.getDelta()),
                    cg.isSuspiciousGrowth() ? "GROWING" : "NORMAL"
            });
        }
    }

    private void updateSelectedSuspectDetail() {
        int row = suspectsTable.getSelectedRow();
        RetentionAnalyzer.AnalysisResult result = this.latestResult;
        if (row < 0 || result == null || row >= result.getSuspects().size()) {
            return;
        }
        LeakSuspect s = result.getSuspects().get(row);
        RetentionMetrics m = s.getMetrics();
        StringBuilder sb = new StringBuilder();
        sb.append("Class           : ").append(m.getClassName()).append('\n');
        sb.append("Severity        : ").append(s.getSeverity()).append(" (score=")
                .append(String.format(Locale.US, "%.1f", s.getSuspicionScore())).append(")\n");
        sb.append("Reason          : ").append(s.getReason()).append('\n');
        sb.append("Top Alloc Sites : ").append(String.join(", ", m.getTopAllocationSites())).append('\n');
        sb.append("Sample Stack    :\n");
        if (!m.getSampleStackTrace().isEmpty()) {
            for (String line : m.getSampleStackTrace().split("\n")) {
                sb.append("    at ").append(line).append('\n');
            }
        }
        suspectDetailArea.setText(sb.toString());
        suspectDetailArea.setCaretPosition(0);
    }

    private LeakWatchConfig buildConfigFromUi() {
        return new LeakWatchConfig.Builder()
                .mode(LeakWatchConfig.Mode.GUI)
                .demoCycles((Integer) cyclesSpinner.getValue())
                .samplingIntervalMs(((Integer) intervalSpinner.getValue()).longValue())
                .objectAgeThresholdMs(((Integer) ageThresholdSpinner.getValue()).longValue())
                .gcSurvivalThreshold((Integer) gcThresholdSpinner.getValue())
                .heapUsageThresholdPercent(config.getHeapUsageThresholdPercent())
                .allocationThresholdBytes(config.getAllocationThresholdBytes())
                .suspectInstanceThreshold(config.getSuspectInstanceThreshold())
                .maxStackDepth(config.getMaxStackDepth())
                .outputDirectory(config.getOutputDirectory())
                .targetWorkloadName(config.getTargetWorkloadName())
                .triggerGcOnAnalysis(true)
                .build();
    }

    private void appendLogLine(String line) {
        if (logArea != null) {
            logArea.append(line + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }
    }

    private void shutdownAndExit() {
        if (refreshTimer != null) {
            refreshTimer.stop();
        }
        if (logger != null) {
            logger.info("LeakWatchGui", "Closing LeakWatch GUI cleanly.");
            logger.close();
        }
        dispose();
        System.exit(0);
    }

    private static JLabel styledLabel(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(TEXT_LIGHT);
        return label;
    }

    private static JButton styledButton(String text, Color bg) {
        JButton btn = new JButton(text);
        btn.setBackground(bg);
        btn.setForeground(Color.WHITE);
        btn.setFocusPainted(false);
        btn.setOpaque(true);
        btn.setBorderPainted(false);
        return btn;
    }

    private static JLabel createKpiValueLabel(String initial) {
        JLabel lbl = new JLabel(initial);
        lbl.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
        lbl.setForeground(TEXT_LIGHT);
        return lbl;
    }

    private static JPanel createKpiCard(String title, JLabel valueLabel, Color accent) {
        JPanel card = new JPanel(new BorderLayout(4, 4));
        card.setBackground(PANEL_DARK);
        card.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(2, 0, 0, 0, accent),
                BorderFactory.createEmptyBorder(8, 10, 8, 10)
        ));
        JLabel titleLbl = new JLabel(title);
        titleLbl.setForeground(TEXT_MUTED);
        titleLbl.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        card.add(titleLbl, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        return card;
    }

    /**
     * Custom Swing panel that renders a live line chart of heap usage (MB).
     */
    private static final class HeapChartPanel extends JPanel {
        private static final int MAX_SAMPLES = 80;
        private final List<Double> samples = new ArrayList<>();

        HeapChartPanel() {
            setBackground(new Color(18, 21, 28));
            setBorder(BorderFactory.createTitledBorder(
                    BorderFactory.createLineBorder(new Color(50, 58, 72)),
                    "Live Heap Usage (MB)",
                    0, 0, null, TEXT_MUTED
            ));
        }

        void addSample(double heapMb) {
            samples.add(heapMb);
            if (samples.size() > MAX_SAMPLES) {
                samples.remove(0);
            }
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (samples.size() < 2) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();
            int padLeft = 48;
            int padRight = 16;
            int padTop = 24;
            int padBottom = 18;
            int plotW = Math.max(1, w - padLeft - padRight);
            int plotH = Math.max(1, h - padTop - padBottom);

            double maxVal = 1.0;
            for (double v : samples) {
                if (v > maxVal) {
                    maxVal = v;
                }
            }
            maxVal *= 1.15;

            g2.setColor(new Color(45, 52, 66));
            for (int i = 0; i <= 3; i++) {
                int y = padTop + (plotH * i) / 3;
                g2.drawLine(padLeft, y, padLeft + plotW, y);
                double labelVal = maxVal * (1.0 - i / 3.0);
                g2.setColor(TEXT_MUTED);
                g2.drawString(String.format(Locale.US, "%.1f", labelVal), 6, y + 4);
                g2.setColor(new Color(45, 52, 66));
            }

            g2.setColor(ACCENT_BLUE);
            g2.setStroke(new BasicStroke(2.0f));
            int n = samples.size();
            int prevX = padLeft;
            int prevY = padTop + (int) ((1.0 - samples.get(0) / maxVal) * plotH);
            for (int i = 1; i < n; i++) {
                int x = padLeft + (int) ((i * (double) plotW) / (MAX_SAMPLES - 1));
                int y = padTop + (int) ((1.0 - samples.get(i) / maxVal) * plotH);
                g2.drawLine(prevX, prevY, x, y);
                prevX = x;
                prevY = y;
            }
            g2.dispose();
        }
    }
}
