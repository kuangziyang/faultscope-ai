package com.example.demo;

import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

@Component
public class DemoSchemaInitializer implements CommandLineRunner {
    private final DataSource dataSource;

    public DemoSchemaInitializer(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(String... args) throws SQLException {
        System.out.println("FaultScope demo datasource: " + dataSource.getClass().getName());
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    create table if not exists order_item (
                        id bigint primary key,
                        order_id bigint not null,
                        status varchar(32) not null,
                        updated_at timestamp not null default current_timestamp on update current_timestamp
                    )
                    """);
            try (PreparedStatement preparedStatement = connection.prepareStatement("""
                    insert into order_item(id, order_id, status)
                    values (1, 10086, 'INIT')
                    on duplicate key update status = values(status)
                    """)) {
                preparedStatement.executeUpdate();
            }
        }
    }
}
