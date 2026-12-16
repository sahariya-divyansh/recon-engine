package com.reconengine.shared.persistence;

import com.reconengine.shared.security.CurrentActor;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;

/**
 * Tags every transaction with the acting user ({@code set_config('app.actor', ..., true)}, scoped to the
 * transaction). The audit triggers read it, so audit rows carry a real actor without any service having to
 * remember to pass one.
 */
public class ActorAwareTransactionManager extends JdbcTransactionManager {

    public ActorAwareTransactionManager(DataSource dataSource) {
        super(dataSource);
    }

    @Override
    protected void prepareTransactionalConnection(Connection connection, TransactionDefinition definition)
            throws SQLException {
        super.prepareTransactionalConnection(connection, definition);
        try (PreparedStatement statement = connection.prepareStatement("SELECT set_config('app.actor', ?, true)")) {
            statement.setString(1, CurrentActor.get());
            statement.execute();
        }
    }
}
