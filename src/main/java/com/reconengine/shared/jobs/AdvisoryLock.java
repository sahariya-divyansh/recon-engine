package com.reconengine.shared.jobs;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * A PostgreSQL session-level advisory lock held on a dedicated connection. If the process dies, the
 * connection drops and PostgreSQL releases the lock automatically: no stale lock rows, no lease expiry
 * guesswork.
 */
public final class AdvisoryLock implements AutoCloseable {

    private final Connection connection;
    private final String name;

    private AdvisoryLock(Connection connection, String name) {
        this.connection = connection;
        this.name = name;
    }

    public static Optional<AdvisoryLock> tryAcquire(DataSource dataSource, String name) {
        try {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(true);
            try (PreparedStatement ps =
                    connection.prepareStatement("SELECT pg_try_advisory_lock(hashtextextended(?, 0))")) {
                ps.setString(1, name);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    if (rs.getBoolean(1)) {
                        return Optional.of(new AdvisoryLock(connection, name));
                    }
                }
            }
            connection.close();
            return Optional.empty();
        } catch (SQLException e) {
            throw new DataAccessResourceFailureException("Could not acquire advisory lock " + name, e);
        }
    }

    @Override
    public void close() {
        try (connection;
                PreparedStatement ps =
                        connection.prepareStatement("SELECT pg_advisory_unlock(hashtextextended(?, 0))")) {
            ps.setString(1, name);
            ps.execute();
        } catch (SQLException e) {
            // Closing the connection releases the lock anyway.
        }
    }
}
