package com.example.order;

import com.example.demo.DemoTransactionTimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class OrderService {
    private final DataSource dataSource;
    private final InventoryClient inventoryClient;
    private final int lockWaitTimeoutSeconds;
    private final List<LeakedTransaction> leakedTransactions = new ArrayList<>();

    public OrderService(DataSource dataSource, InventoryClient inventoryClient,
                        @Value("${demo.lock-wait-timeout-seconds:3}") int lockWaitTimeoutSeconds) {
        this.dataSource = dataSource;
        this.inventoryClient = inventoryClient;
        this.lockWaitTimeoutSeconds = lockWaitTimeoutSeconds;
    }

    public void resetDemoData() throws SQLException {
        releaseLeakedTransactions();
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        PreparedStatement statement = connection.prepareStatement("""
                 update order_item
                 set status = 'INIT'
                 where order_id = ?
                 """);
        statement.setLong(1, 10086L);
        statement.executeUpdate();
    }

    public synchronized String openLeakedTransaction(long orderId) throws SQLException {
        Connection connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        String lockId = UUID.randomUUID().toString();
        try (var statement = connection.prepareStatement("""
                update order_item
                set status = ?
                where order_id = ?
                """)) {
            statement.setString(1, "LOCKED_BY_LEAKED_TX_" + lockId.substring(0, 8));
            statement.setLong(2, orderId);
            statement.executeUpdate();
        }
        leakedTransactions.add(new LeakedTransaction(lockId, connection));
        return lockId;
    }

    public synchronized int releaseLeakedTransactions() {
        int released = 0;
        for (LeakedTransaction leaked : leakedTransactions) {
            try {
                leaked.connection().rollback();
                leaked.connection().close();
                released++;
            } catch (SQLException ignored) {
                // Demo cleanup best effort.
            }
        }
        leakedTransactions.clear();
        return released;
    }

    public void submitOrder(long orderId, String traceId) {
        inventoryClient.reserve(orderId);
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("set innodb_lock_wait_timeout = " + lockWaitTimeoutSeconds);
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    update order_item
                    set status = 'PAID'
                    where order_id = ?
                    """)) {
                statement.setLong(1, orderId);
                statement.executeUpdate();
            }
            connection.commit();
        } catch (SQLException e) {
            throw new DemoTransactionTimeoutException(traceId, """
                    MySQL transaction timed out because another manual transaction was opened and never closed.
                    SQL: update order_item set status='PAID' where order_id=%d
                    Suspected root cause: leaked manual JDBC transaction keeps row lock on order_item.
                    """.formatted(orderId), e);
        }
    }

    private record LeakedTransaction(String id, Connection connection) {
    }
}
