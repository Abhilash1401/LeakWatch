package com.leakwatch.database;

import com.leakwatch.tracker.PidLeakChecker;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * MySQL persistence for PID diagnostics. Database and table creation are
 * separate explicit operations so the UI can ask before making either change.
 */
public final class MySqlDatabase {

    private static final Map<String, String> TABLE_DDL = createTableDefinitions();

    private final MySqlConnectionConfig config;

    public MySqlDatabase(MySqlConnectionConfig config) {
        this.config = config;
    }

    public void testServerConnection() throws SQLException {
        try (Connection ignored = openServerConnection()) {
            // Opening the connection verifies credentials and server reachability.
        }
    }

    public boolean databaseExists() throws SQLException {
        String sql = "SELECT 1 FROM INFORMATION_SCHEMA.SCHEMATA WHERE SCHEMA_NAME = ?";
        try (Connection connection = openServerConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, config.getDatabase());
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    public void createDatabase() throws SQLException {
        String sql = "CREATE DATABASE IF NOT EXISTS `" + config.getDatabase()
                + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci";
        try (Connection connection = openServerConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    public Set<String> getMissingTables() throws SQLException {
        Set<String> existing = new LinkedHashSet<>();
        String sql = "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = ?";
        try (Connection connection = openDatabaseConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, config.getDatabase());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    existing.add(result.getString(1).toLowerCase(java.util.Locale.ROOT));
                }
            }
        }

        Set<String> missing = new LinkedHashSet<>();
        for (String table : TABLE_DDL.keySet()) {
            if (!existing.contains(table)) {
                missing.add(table);
            }
        }
        return missing;
    }

    public void createMissingTables(Set<String> missingTables) throws SQLException {
        try (Connection connection = openDatabaseConnection();
             Statement statement = connection.createStatement()) {
            for (String table : TABLE_DDL.keySet()) {
                if (missingTables.contains(table)) {
                    statement.executeUpdate(TABLE_DDL.get(table));
                }
            }
        }
    }

    public String savePidCheck(
            PidLeakChecker.PidCheckResult result,
            String processName,
            int durationSeconds) throws SQLException {
        String checkId = UUID.randomUUID().toString();
        String insertCheck = "INSERT INTO leakwatch_pid_checks ("
                + "check_id, pid, process_name, verdict, reason, started_at, completed_at, "
                + "duration_seconds, t1_heap_bytes, t2_heap_bytes, max_heap_bytes, heap_delta_bytes, "
                + "growth_rate_kb_sec, heap_usage_percent, t1_gc_count, t2_gc_count"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String insertSample = "INSERT INTO leakwatch_heap_samples "
                + "(check_id, sample_index, sampled_at, heap_used_bytes) VALUES (?, ?, ?, ?)";
        String insertGrowth = "INSERT INTO leakwatch_class_growth "
                + "(check_id, class_name, before_instances, after_instances, delta_instances, delta_bytes) "
                + "VALUES (?, ?, ?, ?, ?, ?)";

        try (Connection connection = openDatabaseConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement statement = connection.prepareStatement(insertCheck)) {
                    statement.setString(1, checkId);
                    statement.setLong(2, Long.parseLong(result.getPid()));
                    statement.setString(3, truncate(processName == null ? "" : processName, 1024));
                    statement.setString(4, result.getVerdict());
                    statement.setString(5, result.getReason());
                    statement.setTimestamp(6, new Timestamp(result.getStartedAtMillis()));
                    statement.setTimestamp(7, new Timestamp(result.getCompletedAtMillis()));
                    statement.setInt(8, durationSeconds);
                    statement.setLong(9, result.getT1HeapBytes());
                    statement.setLong(10, result.getT2HeapBytes());
                    statement.setLong(11, result.getMaxHeapBytes());
                    statement.setLong(12, result.getHeapDeltaBytes());
                    statement.setDouble(13, result.getGrowthRateKbPerSec());
                    statement.setDouble(14, result.getHeapUsagePercent());
                    statement.setLong(15, result.getT1GcCount());
                    statement.setLong(16, result.getT2GcCount());
                    statement.executeUpdate();
                }

                try (PreparedStatement statement = connection.prepareStatement(insertSample)) {
                    int index = 0;
                    for (PidLeakChecker.HeapSample sample : result.getHeapSamples()) {
                        statement.setString(1, checkId);
                        statement.setInt(2, index++);
                        statement.setTimestamp(3, new Timestamp(sample.getCapturedAtMillis()));
                        statement.setLong(4, sample.getHeapUsedBytes());
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }

                try (PreparedStatement statement = connection.prepareStatement(insertGrowth)) {
                    for (PidLeakChecker.ClassGrowth growth : result.getGrowingClasses()) {
                        statement.setString(1, checkId);
                        statement.setString(2, growth.getClassName());
                        statement.setLong(3, growth.getBeforeInstances());
                        statement.setLong(4, growth.getAfterInstances());
                        statement.setLong(5, growth.getDeltaInstances());
                        statement.setLong(6, growth.getDeltaBytes());
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
                connection.commit();
                return checkId;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    public List<PidCheckRecord> getRecentChecks(int limit) throws SQLException {
        String sql = "SELECT check_id, pid, process_name, verdict, completed_at, heap_delta_bytes "
                + "FROM leakwatch_pid_checks ORDER BY completed_at DESC LIMIT ?";
        List<PidCheckRecord> records = new ArrayList<>();
        try (Connection connection = openDatabaseConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, Math.max(1, Math.min(limit, 100)));
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    records.add(new PidCheckRecord(
                            result.getString("check_id"),
                            result.getLong("pid"),
                            result.getString("process_name"),
                            result.getString("verdict"),
                            result.getTimestamp("completed_at").toInstant(),
                            result.getLong("heap_delta_bytes")
                    ));
                }
            }
        }
        return records;
    }

    private Connection openServerConnection() throws SQLException {
        return DriverManager.getConnection(
                config.getServerJdbcUrl(), config.getUsername(), config.getPassword());
    }

    private Connection openDatabaseConnection() throws SQLException {
        return DriverManager.getConnection(
                config.getDatabaseJdbcUrl(), config.getUsername(), config.getPassword());
    }

    private static String truncate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private static Map<String, String> createTableDefinitions() {
        Map<String, String> tables = new LinkedHashMap<>();
        tables.put("leakwatch_pid_checks", """
                CREATE TABLE IF NOT EXISTS leakwatch_pid_checks (
                    check_id CHAR(36) NOT NULL PRIMARY KEY,
                    pid BIGINT UNSIGNED NOT NULL,
                    process_name VARCHAR(1024) NOT NULL,
                    verdict VARCHAR(16) NOT NULL,
                    reason TEXT NOT NULL,
                    started_at TIMESTAMP(3) NOT NULL,
                    completed_at TIMESTAMP(3) NOT NULL,
                    duration_seconds INT NOT NULL,
                    t1_heap_bytes BIGINT NOT NULL,
                    t2_heap_bytes BIGINT NOT NULL,
                    max_heap_bytes BIGINT NOT NULL,
                    heap_delta_bytes BIGINT NOT NULL,
                    growth_rate_kb_sec DOUBLE NOT NULL,
                    heap_usage_percent DOUBLE NOT NULL,
                    t1_gc_count BIGINT NOT NULL,
                    t2_gc_count BIGINT NOT NULL,
                    INDEX idx_pid_checks_completed (completed_at),
                    INDEX idx_pid_checks_pid (pid)
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        tables.put("leakwatch_heap_samples", """
                CREATE TABLE IF NOT EXISTS leakwatch_heap_samples (
                    check_id CHAR(36) NOT NULL,
                    sample_index INT NOT NULL,
                    sampled_at TIMESTAMP(3) NOT NULL,
                    heap_used_bytes BIGINT NOT NULL,
                    PRIMARY KEY (check_id, sample_index),
                    CONSTRAINT fk_leakwatch_samples_check
                        FOREIGN KEY (check_id) REFERENCES leakwatch_pid_checks(check_id)
                        ON DELETE CASCADE
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        tables.put("leakwatch_class_growth", """
                CREATE TABLE IF NOT EXISTS leakwatch_class_growth (
                    check_id CHAR(36) NOT NULL,
                    class_name VARCHAR(512) NOT NULL,
                    before_instances BIGINT NOT NULL,
                    after_instances BIGINT NOT NULL,
                    delta_instances BIGINT NOT NULL,
                    delta_bytes BIGINT NOT NULL,
                    PRIMARY KEY (check_id, class_name),
                    CONSTRAINT fk_leakwatch_growth_check
                        FOREIGN KEY (check_id) REFERENCES leakwatch_pid_checks(check_id)
                        ON DELETE CASCADE
                ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                """);
        return Collections.unmodifiableMap(tables);
    }

    public static final class PidCheckRecord {
        private final String checkId;
        private final long pid;
        private final String processName;
        private final String verdict;
        private final Instant completedAt;
        private final long heapDeltaBytes;

        private PidCheckRecord(
                String checkId,
                long pid,
                String processName,
                String verdict,
                Instant completedAt,
                long heapDeltaBytes) {
            this.checkId = checkId;
            this.pid = pid;
            this.processName = processName;
            this.verdict = verdict;
            this.completedAt = completedAt;
            this.heapDeltaBytes = heapDeltaBytes;
        }

        public String getCheckId() {
            return checkId;
        }

        public long getPid() {
            return pid;
        }

        public String getProcessName() {
            return processName;
        }

        public String getVerdict() {
            return verdict;
        }

        public Instant getCompletedAt() {
            return completedAt;
        }

        public long getHeapDeltaBytes() {
            return heapDeltaBytes;
        }
    }
}
