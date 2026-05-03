package com.example.demo;

import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DemoSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbcTemplate;

    public DemoSchemaInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(String... args) {
        jdbcTemplate.execute("""
                create table if not exists order_item (
                    id bigint primary key,
                    order_id bigint not null,
                    status varchar(32) not null,
                    updated_at timestamp not null default current_timestamp on update current_timestamp
                )
                """);
        jdbcTemplate.update("""
                insert into order_item(id, order_id, status)
                values (1, 10086, 'INIT')
                on duplicate key update status = values(status)
                """);
    }
}
