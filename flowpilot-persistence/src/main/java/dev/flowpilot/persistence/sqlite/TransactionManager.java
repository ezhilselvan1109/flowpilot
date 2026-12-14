package dev.flowpilot.persistence.sqlite;

import dev.flowpilot.domain.exception.FlowpilotException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Atomic SQLite transaction coordinator supporting top-level ACID commits/rollbacks and
 * savepoint-based nested transactions on thread-bound connections (TASK-022).
 */
public class TransactionManager {

    private final SqliteConnectionManager connectionManager;
    private final ThreadLocal<Connection> activeConnection = new ThreadLocal<>();
    private final AtomicLong savepointSequence = new AtomicLong();

    /**
     * Creates a transaction manager backed by {@code connectionManager}.
     *
     * @param connectionManager configured SQLite connection factory
     */
    public TransactionManager(SqliteConnectionManager connectionManager) {
        this.connectionManager = Objects.requireNonNull(connectionManager, "connectionManager must not be null");
    }

    /**
     * Executes {@code work} inside an atomic transaction returning a result. If already inside an
     * active transaction on the current thread, uses a SQLite {@link Savepoint} so inner failures
     * can roll back independently without breaking the outer connection lifecycle.
     *
     * @param work transactional callback
     * @param <T>  result type
     * @return result produced by {@code work}
     */
    public <T> T inTransaction(SqlWork<T> work) {
        Objects.requireNonNull(work, "work must not be null");
        Connection existing = activeConnection.get();
        if (existing != null) {
            return executeNestedSavepoint(existing, work);
        }
        return executeTopLevelTransaction(work);
    }

    /**
     * Executes {@code action} inside an atomic transaction returning no value.
     *
     * @param action transactional callback
     */
    public void inTransactionVoid(SqlAction action) {
        Objects.requireNonNull(action, "action must not be null");
        inTransaction(connection -> {
            action.execute(connection);
            return null;
        });
    }

    /**
     * Executes {@code work} against the current active transaction connection if one is bound, or
     * opens and closes a dedicated standalone connection otherwise.
     *
     * @param work database work callback
     * @param <T>  result type
     * @return result produced by {@code work}
     */
    public <T> T withConnection(SqlWork<T> work) {
        Objects.requireNonNull(work, "work must not be null");
        Connection bound = activeConnection.get();
        if (bound != null) {
            try {
                return work.execute(bound);
            } catch (SQLException ex) {
                throw new FlowpilotException("PERSISTENCE_SQL_ERROR", "SQLite operation failed", ex);
            }
        }
        try (Connection connection = connectionManager.openConnection()) {
            return work.execute(connection);
        } catch (SQLException ex) {
            throw new FlowpilotException("PERSISTENCE_SQL_ERROR", "SQLite operation failed", ex);
        }
    }

    private <T> T executeTopLevelTransaction(SqlWork<T> work) {
        Connection connection = connectionManager.openConnection();
        boolean previousAutoCommit = true;
        Throwable failure = null;
        try {
            previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            activeConnection.set(connection);

            T result = work.execute(connection);
            connection.commit();
            return result;
        } catch (Throwable ex) {
            failure = ex;
            rollbackQuietly(connection, ex);
            throw rethrowPreservingException(ex);
        } finally {
            activeConnection.remove();
            restoreAndClose(connection, previousAutoCommit, failure);
        }
    }

    private <T> T executeNestedSavepoint(Connection connection, SqlWork<T> work) {
        String name = "fp_sp_" + savepointSequence.incrementAndGet();
        Savepoint savepoint;
        try {
            savepoint = connection.setSavepoint(name);
        } catch (SQLException ex) {
            throw new FlowpilotException("PERSISTENCE_TRANSACTION_ERROR", "Failed to create SQLite savepoint", ex);
        }
        try {
            T result = work.execute(connection);
            connection.releaseSavepoint(savepoint);
            return result;
        } catch (Throwable ex) {
            rollbackSavepointQuietly(connection, savepoint, ex);
            throw rethrowPreservingException(ex);
        }
    }

    private static RuntimeException rethrowPreservingException(Throwable ex) {
        if (ex instanceof RuntimeException runtimeEx) {
            return runtimeEx;
        }
        if (ex instanceof Error error) {
            throw error;
        }
        return new FlowpilotException("PERSISTENCE_TRANSACTION_ERROR", "Transaction execution failed", ex);
    }

    private static void rollbackQuietly(Connection connection, Throwable root) {
        try {
            if (!connection.isClosed()) {
                connection.rollback();
            }
        } catch (SQLException rollbackEx) {
            root.addSuppressed(rollbackEx);
        }
    }

    private static void rollbackSavepointQuietly(Connection connection, Savepoint savepoint, Throwable root) {
        try {
            if (!connection.isClosed()) {
                connection.rollback(savepoint);
            }
        } catch (SQLException rollbackEx) {
            root.addSuppressed(rollbackEx);
        }
    }

    private static void restoreAndClose(Connection connection, boolean autoCommit, Throwable failure) {
        try {
            if (!connection.isClosed() && connection.getAutoCommit() != autoCommit) {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException ex) {
            if (failure != null) {
                failure.addSuppressed(ex);
            }
        } finally {
            try {
                connection.close();
            } catch (SQLException closeEx) {
                if (failure != null) {
                    failure.addSuppressed(closeEx);
                } else {
                    throw new FlowpilotException("PERSISTENCE_CONNECTION_ERROR", "Failed to close connection", closeEx);
                }
            }
        }
    }

    /**
     * Functional work block receiving an active SQL {@link Connection} and returning a value.
     *
     * @param <T> result type
     */
    @FunctionalInterface
    public interface SqlWork<T> {
        T execute(Connection connection) throws SQLException;
    }

    /**
     * Functional work block receiving an active SQL {@link Connection}.
     */
    @FunctionalInterface
    public interface SqlAction {
        void execute(Connection connection) throws SQLException;
    }
}
