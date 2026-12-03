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

/**
 * The Postgres session advisory lock that serialises everything allowed to read the outbox and the
 * ClickHouse derived tables as one consistent whole: the relay and the nightly reconciliation.
 *
 * <p>The lock lives on a connection opened outside the pool, so it dies with that connection instead
 * of lingering in a pooled one when a run is aborted.
 */
@Component
public class RelayLock {
    private static final Logger LOGGER = LoggerFactory.getLogger(RelayLock.class);
    private static final long ADVISORY_LOCK_KEY = 0x4D43_5554_494C_5253L;

    private final ConnectionFactory connections;

    @Autowired
    public RelayLock(DataSourceProperties dataSource) {
        this(() -> DriverManager.getConnection(
                dataSource.determineUrl(), dataSource.determineUsername(), dataSource.determinePassword()));
    }

    RelayLock(ConnectionFactory connections) {
        this.connections = connections;
    }

    /**
     * Runs {@code action} while holding the lock. The action receives the lock's connection so it can
     * check, before a write, that the lock is still held.
     *
     * @return the action's result, or empty if another holder has the lock and the action didn't run
     */
    public <T> Optional<T> runLocked(LockedAction<T> action) throws SQLException {
        try (Connection lock = this.connections.open()) {
            if (!tryLock(lock)) {
                return Optional.empty();
            }
            try {
                return Optional.ofNullable(action.run(lock));
            } finally {
                unlock(lock);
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
