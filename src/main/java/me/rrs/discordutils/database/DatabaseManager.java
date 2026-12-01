package me.rrs.discordutils.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import dev.dejvokep.boostedyaml.YamlDocument;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Locale;

/**
 * Manages the shared HikariCP connection pool for SQLite, MySQL/MariaDB, and PostgreSQL.
 */
public final class DatabaseManager {

    public enum DatabaseType {
        SQLITE,
        MYSQL,
        POSTGRESQL
    }

    private final JavaPlugin plugin;
    private HikariDataSource dataSource;
    private DatabaseType databaseType;

    public DatabaseManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void initialize(YamlDocument mainConfig) {
        close();

        String rawUrl = mainConfig.getString("Database.URL", "jdbc:sqlite:DiscordUtils.sqlite");
        String username = mainConfig.getString("Database.User", "");
        String password = mainConfig.getString("Database.Password", "");

        if (rawUrl == null || rawUrl.isBlank()) {
            rawUrl = "jdbc:sqlite:DiscordUtils.sqlite";
        }

        String lowerUrl = rawUrl.toLowerCase(Locale.ROOT);
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("DiscordUtils-Pool");

        if (lowerUrl.startsWith("jdbc:mysql:") || lowerUrl.startsWith("jdbc:mariadb:")) {
            this.databaseType = DatabaseType.MYSQL;
            hikari.setDriverClassName(lowerUrl.startsWith("jdbc:mariadb:")
                    ? "org.mariadb.jdbc.Driver"
                    : "com.mysql.cj.jdbc.Driver");
            hikari.setJdbcUrl(rawUrl);
            hikari.setMaximumPoolSize(10);
            hikari.addDataSourceProperty("cachePrepStmts", "true");
            hikari.addDataSourceProperty("prepStmtCacheSize", "250");
            hikari.addDataSourceProperty("prepStmtCacheSqlLimit", "2048");
            applyCredentials(hikari, username, password);
        } else if (lowerUrl.startsWith("jdbc:postgresql:")) {
            this.databaseType = DatabaseType.POSTGRESQL;
            hikari.setDriverClassName("org.postgresql.Driver");
            hikari.setJdbcUrl(rawUrl);
            hikari.setMaximumPoolSize(10);
            hikari.addDataSourceProperty("cachePreparedStatements", "true");
            hikari.addDataSourceProperty("prepareThreshold", "3");
            applyCredentials(hikari, username, password);
        } else if (lowerUrl.startsWith("jdbc:sqlite:")) {
            this.databaseType = DatabaseType.SQLITE;
            hikari.setDriverClassName("org.sqlite.JDBC");
            hikari.setJdbcUrl(resolveSqliteUrl(rawUrl));
            hikari.setMaximumPoolSize(1);
            hikari.setConnectionTestQuery("SELECT 1");
            hikari.addDataSourceProperty("busy_timeout", "5000");
        } else {
            throw new IllegalArgumentException("Unsupported Database.URL: " + rawUrl
                    + " (expected jdbc:sqlite:, jdbc:mysql:, jdbc:mariadb:, or jdbc:postgresql:)");
        }

        this.dataSource = new HikariDataSource(hikari);
        plugin.getLogger().info("Database initialized (" + databaseType + ").");
    }

    private void applyCredentials(HikariConfig hikari, String username, String password) {
        if (username != null && !username.isBlank()) {
            hikari.setUsername(username);
        }
        if (password != null && !password.isBlank()) {
            hikari.setPassword(password);
        }
    }

    private String resolveSqliteUrl(String rawUrl) {
        String filePart = rawUrl.substring("jdbc:sqlite:".length()).trim();
        if (filePart.isEmpty()) {
            filePart = "DiscordUtils.sqlite";
        }
        File target = new File(filePart);
        if (!target.isAbsolute()) {
            File dataFolder = plugin.getDataFolder();
            if (!dataFolder.exists()) {
                dataFolder.mkdirs();
            }
            target = new File(dataFolder, filePart);
        } else if (target.getParentFile() != null && !target.getParentFile().exists()) {
            target.getParentFile().mkdirs();
        }
        return "jdbc:sqlite:" + target.getAbsolutePath();
    }

    public Connection getConnection() throws SQLException {
        if (dataSource == null || dataSource.isClosed()) {
            throw new SQLException("Database connection pool is not initialized.");
        }
        return dataSource.getConnection();
    }

    public DatabaseType getDatabaseType() {
        return databaseType;
    }

    public boolean isInitialized() {
        return dataSource != null && !dataSource.isClosed();
    }

    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
        }
        dataSource = null;
    }
}
