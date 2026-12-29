package com.leakwatch.database;

/**
 * In-memory MySQL connection settings. Passwords are never included in
 * {@link #toString()} or persisted by LeakWatch.
 */
public final class MySqlConnectionConfig {

    private final String host;
    private final int port;
    private final String database;
    private final String username;
    private final String password;
    private final boolean requireTls;

    public MySqlConnectionConfig(
            String host,
            int port,
            String database,
            String username,
            String password,
            boolean requireTls) {
        this.host = requireHost(host);
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 1 and 65535");
        }
        this.port = port;
        this.database = requireDatabase(database);
        this.username = requireUsername(username);
        this.password = password == null ? "" : password;
        this.requireTls = requireTls;
    }

    private static String requireHost(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Host must not be blank");
        }
        String host = value.trim();
        boolean bracketedIpv6 = host.startsWith("[") && host.endsWith("]")
                && host.substring(1, host.length() - 1).matches("[A-Fa-f0-9:.]+");
        if (!bracketedIpv6 && !host.matches("[A-Za-z0-9.-]+")) {
            throw new IllegalArgumentException("Host must be a hostname or IP address");
        }
        return host;
    }

    private static String requireDatabase(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_]{1,64}")) {
            throw new IllegalArgumentException("Database must be 1-64 letters, digits, or underscores");
        }
        return value;
    }

    private static String requireUsername(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Username must not be blank");
        }
        return value.trim();
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getDatabase() {
        return database;
    }

    public String getUsername() {
        return username;
    }

    String getPassword() {
        return password;
    }

    String getServerJdbcUrl() {
        return "jdbc:mariadb://" + host + ":" + port
                + "/?connectTimeout=5000&socketTimeout=15000&serverTimezone=UTC&sslMode="
                + (requireTls ? "verify-full" : "disable");
    }

    String getDatabaseJdbcUrl() {
        return "jdbc:mariadb://" + host + ":" + port + "/" + database
                + "?connectTimeout=5000&socketTimeout=15000&serverTimezone=UTC&sslMode="
                + (requireTls ? "verify-full" : "disable");
    }

    @Override
    public String toString() {
        return "MySqlConnectionConfig{host='" + host + "', port=" + port
                + ", database='" + database + "', username='" + username
                + "', requireTls=" + requireTls + "}";
    }
}
