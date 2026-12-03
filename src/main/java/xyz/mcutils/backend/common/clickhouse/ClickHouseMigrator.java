package xyz.mcutils.backend.common.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.command.CommandSettings;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Applies versioned {@code V<n>__<description>.sql} files to ClickHouse in version order and
 * records each one in the {@code schema_migrations} table.
 *
 * <p>ClickHouse DDL is not transactional, so a file that fails halfway is not recorded and is rerun
 * whole on the next start. Every statement must therefore be idempotent ({@code IF NOT EXISTS},
 * {@code IF EXISTS}).
 *
 * <p>Applied files are immutable: a changed checksum, or an applied version without a file, aborts
 * the run. A Postgres session advisory lock is held for the whole run so instances starting
 * together apply migrations one at a time.
 *
 * <p>Statements end with a semicolon at the end of a line. {@code --} comments are stripped from
 * every line, so a string literal must not contain {@code --}.
 */
@Slf4j
public class ClickHouseMigrator {
    private static final long ADVISORY_LOCK_KEY = 0x6D635574696C434CL;
    private static final Pattern FILE_NAME = Pattern.compile("V(\\d+)__([A-Za-z0-9_]+)\\.sql");

    private final Client client;
    private final DataSource lockDataSource;
    private final String locationPattern;
    private final long statementTimeoutMillis;

    /**
     * @param lockDataSource Postgres data source used only to hold the advisory lock
     * @param locationPattern Spring resource pattern matching the migration files
     * @param statementTimeoutMillis network timeout of every statement, which a long DDL such as
     *                              {@code MATERIALIZE} can legitimately need most of
     */
    public ClickHouseMigrator(Client client, DataSource lockDataSource, String locationPattern, long statementTimeoutMillis) {
        this.client = client;
        this.lockDataSource = lockDataSource;
        this.locationPattern = locationPattern;
        this.statementTimeoutMillis = statementTimeoutMillis;
    }

    /**
     * Applies every pending migration.
     *
     * @throws IllegalStateException if a file name is malformed, a version is duplicated, an applied
     *                               file changed or disappeared, or a statement fails
     */
    public void migrate() {
        try (Connection lockConnection = this.lockDataSource.getConnection()) {
            lock(lockConnection);
            try {
                applyPending();
            } finally {
                unlock(lockConnection);
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("ClickHouse migration lock failed", exception);
        }
    }

    private void applyPending() {
        List<MigrationFile> files = loadFiles();
        execute("CREATE TABLE IF NOT EXISTS schema_migrations ("
                + "version UInt32, description String, checksum String, applied_at DateTime64(3, 'UTC')"
                + ") ENGINE = MergeTree ORDER BY version");

        Map<Long, String> appliedChecksums = loadAppliedChecksums();
        Map<Long, MigrationFile> filesByVersion = new HashMap<>();
        for (MigrationFile file : files) {
            filesByVersion.put(file.version(), file);
        }
        for (Map.Entry<Long, String> applied : appliedChecksums.entrySet()) {
            MigrationFile file = filesByVersion.get(applied.getKey());
            if (file == null) {
                throw new IllegalStateException("ClickHouse migration V" + applied.getKey()
                        + " is applied but has no file in " + this.locationPattern);
            }
            if (!file.checksum().equals(applied.getValue())) {
                throw new IllegalStateException("ClickHouse migration " + file.name()
                        + " changed after it was applied (applied checksum " + applied.getValue()
                        + ", file checksum " + file.checksum() + ")");
            }
        }

        for (MigrationFile file : files) {
            if (appliedChecksums.containsKey(file.version())) {
                continue;
            }
            for (String statement : splitStatements(file.sql())) {
                try {
                    execute(statement);
                } catch (RuntimeException exception) {
                    throw new IllegalStateException("ClickHouse migration " + file.name() + " failed on: " + statement, exception);
                }
            }
            execute("INSERT INTO schema_migrations (version, description, checksum, applied_at) "
                            + "VALUES ({version:UInt32}, {description:String}, {checksum:String}, now64(3, 'UTC'))",
                    Map.of("version", file.version(), "description", file.description(), "checksum", file.checksum()));
            log.info("Applied ClickHouse migration {}", file.name());
        }
    }

    private List<MigrationFile> loadFiles() {
        Resource[] resources;
        try {
            resources = new PathMatchingResourcePatternResolver().getResources(this.locationPattern);
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to list ClickHouse migrations at " + this.locationPattern, exception);
        }

        Map<Long, MigrationFile> filesByVersion = new HashMap<>();
        for (Resource resource : resources) {
            String name = resource.getFilename();
            Matcher matcher = name == null ? null : FILE_NAME.matcher(name);
            if (matcher == null || !matcher.matches()) {
                throw new IllegalStateException("ClickHouse migration file name must match V<n>__<description>.sql: " + name);
            }
            long version = Long.parseLong(matcher.group(1));
            byte[] bytes;
            try {
                bytes = resource.getContentAsByteArray();
            } catch (IOException exception) {
                throw new IllegalStateException("Failed to read ClickHouse migration " + name, exception);
            }
            MigrationFile file = new MigrationFile(version, matcher.group(2), name, sha256(bytes), new String(bytes, StandardCharsets.UTF_8));
            MigrationFile duplicate = filesByVersion.put(version, file);
            if (duplicate != null) {
                throw new IllegalStateException("Duplicate ClickHouse migration version " + version + ": "
                        + duplicate.name() + " and " + name);
            }
        }
        List<MigrationFile> files = new ArrayList<>(filesByVersion.values());
        files.sort(Comparator.comparingLong(MigrationFile::version));
        return files;
    }

    private Map<Long, String> loadAppliedChecksums() {
        Map<Long, String> checksums = new HashMap<>();
        for (GenericRecord row : this.client.queryAll("SELECT version, checksum FROM schema_migrations", querySettings())) {
            checksums.put(row.getLong("version"), row.getString("checksum"));
        }
        return checksums;
    }

    private static List<String> splitStatements(String sql) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\\R")) {
            int commentStart = line.indexOf("--");
            String content = (commentStart >= 0 ? line.substring(0, commentStart) : line).stripTrailing();
            if (content.isBlank()) {
                continue;
            }
            if (content.endsWith(";")) {
                current.append(content, 0, content.length() - 1);
                statements.add(current.toString().strip());
                current.setLength(0);
            } else {
                current.append(content).append('\n');
            }
        }
        if (!current.toString().isBlank()) {
            statements.add(current.toString().strip());
        }
        return statements;
    }

    private void execute(String statement) {
        execute(statement, Map.of());
    }

    private void execute(String statement, Map<String, Object> parameters) {
        CommandSettings settings = new CommandSettings();
        settings.setNetworkTimeout(this.statementTimeoutMillis, ChronoUnit.MILLIS);
        try {
            this.client.execute(statement, parameters, settings).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while running a ClickHouse statement", exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("ClickHouse statement failed", exception);
        }
    }

    private QuerySettings querySettings() {
        QuerySettings settings = new QuerySettings();
        settings.setNetworkTimeout(this.statementTimeoutMillis, ChronoUnit.MILLIS);
        return settings;
    }

    private static void lock(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_lock(?)")) {
            statement.setLong(1, ADVISORY_LOCK_KEY);
            statement.execute();
        }
    }

    private static void unlock(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            statement.setLong(1, ADVISORY_LOCK_KEY);
            statement.execute();
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record MigrationFile(long version, String description, String name, String checksum, String sql) {
    }
}
