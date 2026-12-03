package xyz.mcutils.backend.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Properties;

/**
 * The Postgres advisory lock that keeps a single relay moving the event store at a time.
 *
 * <p>The lock is transaction scoped and held in a transaction left open on a connection opened
 * outside the pool. A transaction-pooling pgbouncer pins one server connection for a whole
 * transaction but hands a session's statements to any server connection between transactions, so a
 * session lock would be taken on one backend, checked on another and left behind on a backend the
 * pooler gives to someone else. Ending the transaction, or losing the connection, releases it.
 */
@Component
public class RelayLock {
    private static final Logger LOGGER = LoggerFactory.getLogger(RelayLock.class);
    private static final long ADVISORY_LOCK_KEY = 0x4D43_5554_494C_5253L;
    private static final long KEY_HIGH_WORD = ADVISORY_LOCK_KEY >>> 32;
    private static final long KEY_LOW_WORD = ADVISORY_LOCK_KEY & 0xFFFF_FFFFL;
    private static final String NETWORK_TIMEOUT_SECONDS = "30";

    private final ConnectionFactory connections;

    @Autowired
    public RelayLock(DataSourceProperties dataSource) {
        this(() -> {
            // This connection sits outside the pool and its timeouts, so without its own a dead
            // network would block the relay thread forever.
            Properties properties = new Properties();
            properties.setProperty("user", dataSource.determineUsername());
            properties.setProperty("password", dataSource.determinePassword());
            properties.setProperty("connectTimeout", NETWORK_TIMEOUT_SECONDS);
            properties.setProperty("loginTimeout", NETWORK_TIMEOUT_SECONDS);
            properties.setProperty("socketTimeout", NETWORK_TIMEOUT_SECONDS);
            properties.setProperty("tcpKeepAlive", "true");
            return DriverManager.getConnection(dataSource.determineUrl(), properties);
        });
    }

    RelayLock(ConnectionFactory connections) {
        this.connections = connections;
    }

    /**
     * Runs {@code action} while holding the lock if it is free right now. The action receives the
     * lock's connection so it can check, before a write, that the lock is still held.
     *
     * @return the action's result, or empty if another holder has the lock and the action didn't run
     */
    public <T> Optional<T> runLocked(LockedAction<T> action) throws SQLException {
        try (Connection lock = this.connections.open()) {
            lock.setAutoCommit(false);
            try {
                if (!tryLock(lock)) {
                    return Optional.empty();
                }
                return Optional.ofNullable(action.run(lock));
            } finally {
                release(lock);
            }
        }
    }

    /**
     * Whether the session behind {@code lock} still holds the advisory lock. Unlike
     * {@link Connection#isValid}, this fails for a connection that was silently replaced by a
     * pooler or a failover, which still answers but no longer owns the lock.
     */
    public boolean isHeld(Connection lock) throws SQLException {
        try (PreparedStatement statement = lock.prepareStatement("""
                SELECT EXISTS (
                    SELECT 1 FROM pg_locks
                    WHERE locktype = 'advisory' AND granted AND pid = pg_backend_pid()
                      AND classid::bigint = ? AND objid::bigint = ? AND objsubid = 1
                )
                """)) {
            statement.setLong(1, KEY_HIGH_WORD);
            statement.setLong(2, KEY_LOW_WORD);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static boolean tryLock(Connection lock) throws SQLException {
        try (PreparedStatement statement = lock.prepareStatement("SELECT pg_try_advisory_xact_lock(?)")) {
            statement.setLong(1, ADVISORY_LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static void release(Connection lock) {
        try {
            lock.rollback();
        } catch (SQLException exception) {
            // Closing the connection ends the transaction and releases the lock anyway.
            LOGGER.warn("Could not release the relay lock explicitly", exception);
        }
    }

    @FunctionalInterface
    interface ConnectionFactory {
        Connection open() throws SQLException;
    }

    @FunctionalInterface
    public interface LockedAction<T> {
        T run(Connection lock) throws SQLException;
    }
}
