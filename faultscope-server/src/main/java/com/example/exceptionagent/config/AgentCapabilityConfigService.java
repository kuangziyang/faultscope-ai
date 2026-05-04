package com.example.exceptionagent.config;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AgentCapabilityConfigService {
    private final JdbcTemplate jdbcTemplate;

    public AgentCapabilityConfigService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<AgentCapabilityConfig> list() {
        return jdbcTemplate.query("""
                        select agent_name, config_key, config_value, description
                        from agent_capability_config
                        order by agent_name, config_key
                        """,
                (rs, rowNum) -> new AgentCapabilityConfig(
                        rs.getString("agent_name"),
                        rs.getString("config_key"),
                        rs.getString("config_value"),
                        rs.getString("description")
                ));
    }

    public Map<String, String> valuesFor(String agentName) {
        Map<String, String> values = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                        select config_key, config_value
                        from agent_capability_config
                        where agent_name = ?
                        """,
                agentName);
        for (Map<String, Object> row : rows) {
            values.put(String.valueOf(row.get("config_key")), row.get("config_value") == null ? "" : String.valueOf(row.get("config_value")));
        }
        return values;
    }

    public String value(String agentName, String key, String fallback) {
        List<String> values = jdbcTemplate.query("""
                        select config_value
                        from agent_capability_config
                        where agent_name = ? and config_key = ?
                        """,
                (rs, rowNum) -> rs.getString("config_value"),
                agentName, key);
        if (values.isEmpty() || values.get(0) == null || values.get(0).isBlank()) {
            return fallback;
        }
        return values.get(0);
    }

    public int intValue(String agentName, String key, int fallback) {
        String value = value(agentName, key, "");
        if (value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    @Transactional
    public void saveAll(List<AgentCapabilityConfig> configs) {
        for (AgentCapabilityConfig config : configs) {
            save(config);
        }
    }

    public void save(AgentCapabilityConfig config) {
        Integer count = jdbcTemplate.queryForObject("""
                        select count(*)
                        from agent_capability_config
                        where agent_name = ? and config_key = ?
                        """,
                Integer.class, config.agentName(), config.key());
        if (count != null && count > 0) {
            jdbcTemplate.update("""
                            update agent_capability_config
                            set config_value = ?, description = ?
                            where agent_name = ? and config_key = ?
                            """,
                    config.value(), config.description(), config.agentName(), config.key());
            return;
        }
        jdbcTemplate.update("""
                        insert into agent_capability_config(agent_name, config_key, config_value, description)
                        values (?, ?, ?, ?)
                        """,
                config.agentName(), config.key(), config.value(), config.description());
    }
}
