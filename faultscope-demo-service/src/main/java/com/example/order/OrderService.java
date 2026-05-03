package com.example.order;

import com.example.demo.DemoTransactionTimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class OrderService {
    private final DataSource dataSource;
    private final JdbcTemplate jdbcTemplate;
    private final InventoryClient inventoryClient;
    private final int lockWaitTimeoutSeconds;
    private final List<LeakedTransaction> leakedTransactions = new ArrayList<>();

    public OrderService(DataSource dataSource, JdbcTemplate jdbcTemplate, InventoryClient inventoryClient,
                        @Value("${demo.lock-wait-timeout-seconds:3}") int lockWaitTimeoutSeconds) {
        this.dataSource = dataSource;
        this.jdbcTemplate = jdbcTemplate;
        this.inventoryClient = inventoryClient;
        this.lockWaitTimeoutSeconds = lockWaitTimeoutSeconds;
    }

    public void resetDemoData() {
        releaseLeakedTransactions();
        jdbcTemplate.update("update order_item set status = 'INIT' where order_id = ?", 10086L);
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

    @Transactional(timeout = 10)
    public void submitOrder(long orderId, String traceId) {
        inventoryClient.reserve(orderId);
        try {
            jdbcTemplate.execute("set innodb_lock_wait_timeout = " + lockWaitTimeoutSeconds);
            jdbcTemplate.update("""
                    update order_item
                    set status = 'PAID'
                    where order_id = ?
                    """, orderId);
        } catch (DataAccessException e) {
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

interface InventoryClient {
    void reserve(long orderId);
}

@Service
class LocalInventoryClient implements InventoryClient {
    @Override
    public void reserve(long orderId) {
        // A tiny in-process dependency call keeps the demo close to a real order submission path.
    }
}
