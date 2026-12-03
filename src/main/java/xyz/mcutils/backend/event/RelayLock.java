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
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;

/**
 * The Postgres session advisory lock that serialises everything allowed to move or read the event
 * store as one consistent whole: the relay and the nightly reconciliation.
 *
 * <p>The lock lives on a connection opened outside the pool, so it dies with that connection instead
 * of lingering in a pooled one when a run is aborted.
 */
@Component
public class RelayLock {
    private static final Logger LOGGER = LoggerFactory.getLogger(RelayLock.class);
    private static final long ADVISORY_LOCK_KEY = 0x4D43_5554_494C_5253L;
    private static final long KEY_HIGH_WORD = ADVISORY_LOCK_KEY >>> 32;
    private static final long KEY_LOW_WORD = ADVISORY_LOCK_KEY & 0xFFFF_FFFFL;
    private static final String NETWORK_TIMEOUT_SECONDS = "30";
    private static final Duration RETRY_INTERVAL = Duration.ofMillis(100);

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
     * Runs {@code action} while holding the lock if it is free right now.
     *
     * @return the action's result, or empty if another holder has the lock and the action didn't run
     * @see #runLocked(Duration, LockedAction)
     */
    public <T> Optional<T> runLocked(LockedAction<T> action) throws SQLException {
        return runLocked(Duration.ZERO, action);
    }

    /**
     * Runs {@code action} while holding the lock, waiting up to {@code wait} for another holder to
     * release it. The action receives the lock's connection so it can check, before a write, that the
     * lock is still held.
     *
     * @return the action's result, or empty if the lock stayed taken and the action didn't run
     */
    public <T> Optional<T> runLocked(Duration wait, LockedAction<T> action) throws SQLException {
        try (Connection lock = this.connections.open()) {
            if (!acquire(lock, wait)) {
                return Optional.empty();
            }
            try {
                return Optional.ofNullable(action.run(lock));
            } finally {
                unlock(lock);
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

    private static boolean acquire(Connection lock, Duration wait) throws SQLException {
        long deadline = System.nanoTime() + wait.toNanos();
        while (true) {
            if (tryLock(lock)) {
                return true;
            }
            if (System.nanoTime() >= deadline) {
                return false;
            }
            try {
                Thread.sleep(RETRY_INTERVAL);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static boolean tryLock(Connection lock) throws SQLException {
        try (PreparedStatement statement = lock.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            statement.setLong(1, ADVISORY_LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static void unlock(Connection lock) {
        try (PreparedStatement statement = lock.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            statement.setLong(1, ADVISORY_LOCK_KEY);
            statement.execute();
        } catch (SQLException exception) {
            // Closing the connection releases the lock anyway.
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
