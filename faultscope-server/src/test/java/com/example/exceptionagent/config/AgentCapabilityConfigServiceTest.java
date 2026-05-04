package com.example.exceptionagent.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AgentCapabilityConfigServiceTest {
    private AgentCapabilityConfigService service;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:agent_config_test;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        dataSource.setDriverClassName("org.h2.Driver");
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("drop table if exists agent_capability_config");
        jdbcTemplate.execute("""
                create table agent_capability_config (
                    id bigint auto_increment primary key,
                    agent_name varchar(64) not null,
                    config_key varchar(128) not null,
                    config_value text null,
                    description varchar(512) null,
                    updated_at timestamp not null default current_timestamp,
                    unique key uk_agent_config (agent_name, config_key)
                )
                """);
        service = new AgentCapabilityConfigService(jdbcTemplate);
    }

    @Test
    void savesAndReadsAgentConfiguration() {
        service.saveAll(List.of(
                new AgentCapabilityConfig("CodeAgent", "localPath", "/repo/service-a", "本地代码目录"),
                new AgentCapabilityConfig("CodeAgent", "maxSnippets", "12", "片段数量")
        ));

        assertThat(service.value("CodeAgent", "localPath", "")).isEqualTo("/repo/service-a");
        assertThat(service.intValue("CodeAgent", "maxSnippets", 8)).isEqualTo(12);
        assertThat(service.value("CodeAgent", "repoUrl", "fallback")).isEqualTo("fallback");
        assertThat(service.list()).hasSize(2);
    }

    @Test
    void updatesExistingConfiguration() {
        service.save(new AgentCapabilityConfig("LogAgent", "baseUrl", "http://localhost:3100", "Loki"));
        service.save(new AgentCapabilityConfig("LogAgent", "baseUrl", "http://loki:3100", "Loki"));

        assertThat(service.value("LogAgent", "baseUrl", "")).isEqualTo("http://loki:3100");
        assertThat(service.list()).hasSize(1);
    }
}
