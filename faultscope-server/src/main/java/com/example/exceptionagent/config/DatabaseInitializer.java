package com.example.exceptionagent.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class DatabaseInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DatabaseInitializer.class);

    private final JdbcTemplate jdbcTemplate;

    public DatabaseInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        String databaseName = jdbcTemplate.queryForObject("select database()", String.class);
        log.info("数据库初始化开始：database={}", databaseName);
        jdbcTemplate.execute("""
                create table if not exists agent_capability_config (
                    id bigint primary key auto_increment,
                    agent_name varchar(64) not null,
                    config_key varchar(128) not null,
                    config_value text null,
                    description varchar(512) null,
                    updated_at timestamp not null default current_timestamp on update current_timestamp,
                    unique key uk_agent_config (agent_name, config_key)
                )
                """);
        jdbcTemplate.execute("""
                create table if not exists analysis_session (
                    id varchar(64) primary key,
                    title varchar(255) not null,
                    status varchar(32) not null,
                    created_at timestamp not null default current_timestamp,
                    updated_at timestamp not null default current_timestamp
                )
                """);
        jdbcTemplate.execute("""
                create table if not exists analysis_message (
                    id varchar(64) primary key,
                    session_id varchar(64) not null,
                    role varchar(32) not null,
                    content text not null,
                    created_at timestamp not null default current_timestamp,
                    index idx_session_message (session_id, created_at)
                )
                """);
        log.info("数据库初始化完成：database={} tables=agent_capability_config,analysis_session,analysis_message", databaseName);
    }
}
