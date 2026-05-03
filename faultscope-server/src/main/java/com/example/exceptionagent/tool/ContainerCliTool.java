package com.example.exceptionagent.tool;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Component
public class ContainerCliTool {

    private final CommandRunner commandRunner;
    private final CommandWhitelist whitelist;
    private final String mysqlContainer;
    private final String mysqlUser;
    private final String mysqlPassword;
    private final String redisContainer;

    public ContainerCliTool(
            CommandRunner commandRunner,
            CommandWhitelist whitelist,
            @Value("${mysql.container-name:Mysql8}") String mysqlContainer,
            @Value("${mysql.user:root}") String mysqlUser,
            @Value("${mysql.password:root}") String mysqlPassword,
            @Value("${redis.container-name:Redis}") String redisContainer
    ) {
        this.commandRunner = commandRunner;
        this.whitelist = whitelist;
        this.mysqlContainer = mysqlContainer;
        this.mysqlUser = mysqlUser;
        this.mysqlPassword = mysqlPassword;
        this.redisContainer = redisContainer;
    }

    public CommandResult mysql(String sql) {
        // 所有 MySQL 取证都先过白名单，只允许 SELECT/SHOW/EXPLAIN 等只读诊断命令。
        return whitelist.validate(CommandRequest.mysql(sql))
                .map(error -> new CommandResult(2, error))
                .orElseGet(() -> commandRunner.run(List.of(
                        "podman", "exec", mysqlContainer, "mysql",
                        "-u" + mysqlUser,
                        "-p" + mysqlPassword,
                        "-e", sql
                ), null, Duration.ofSeconds(30)));
    }

    public CommandResult redis(String... args) {
        String command = String.join(" ", args);
        // Redis 也限制为 INFO/SLOWLOG/TTL/MEMORY 等诊断命令，避免 Agent 执行破坏性操作。
        return whitelist.validate(CommandRequest.redis(command))
                .map(error -> new CommandResult(2, error))
                .orElseGet(() -> {
                    List<String> full = new ArrayList<>(List.of("podman", "exec", redisContainer, "redis-cli"));
                    full.addAll(List.of(args));
                    return commandRunner.run(full, null, Duration.ofSeconds(20));
                });
    }
}
