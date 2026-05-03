package com.example.exceptionagent.tool;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CommandWhitelistTest {

    private final CommandWhitelist whitelist = new CommandWhitelist();

    @Test
    void acceptsReadOnlyMysqlCommands() {
        assertThat(whitelist.validate(CommandRequest.mysql("select count(*) from export_tasks"))).isEmpty();
        assertThat(whitelist.validate(CommandRequest.mysql("show processlist"))).isEmpty();
        assertThat(whitelist.validate(CommandRequest.mysql("explain select * from export_tasks"))).isEmpty();
    }

    @Test
    void rejectsMysqlMutationsAndShellControlOperators() {
        assertThat(whitelist.validate(CommandRequest.mysql("drop table users"))).contains("只允许只读 MySQL 命令");
        assertThat(whitelist.validate(CommandRequest.mysql("select * from users; drop table users"))).contains("禁止 shell 控制符");
    }

    @Test
    void acceptsLimitedRedisAndLogcliCommands() {
        assertThat(whitelist.validate(CommandRequest.redis("INFO memory"))).isEmpty();
        assertThat(whitelist.validate(CommandRequest.redis("SLOWLOG GET 10"))).isEmpty();
        assertThat(whitelist.validate(CommandRequest.logcli("{app=\"demo-service\"} |= \"OutOfMemoryError\"", "1h", 50))).isEmpty();
    }

    @Test
    void rejectsUnknownRedisCommandsAndLargeLogQueries() {
        assertThat(whitelist.validate(CommandRequest.redis("CONFIG SET requirepass x"))).contains("不允许的 Redis 诊断命令");
        assertThat(whitelist.validate(CommandRequest.logcli("{app=\"demo-service\"}", "720h", 50))).contains("logcli 查询范围过大");
        assertThat(whitelist.validate(CommandRequest.logcli("{app=\"demo-service\"}", "1h", 5000))).contains("logcli 返回行数过大");
    }
}
