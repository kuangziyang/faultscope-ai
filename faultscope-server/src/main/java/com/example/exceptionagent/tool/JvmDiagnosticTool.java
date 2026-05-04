package com.example.exceptionagent.tool;

import com.example.exceptionagent.config.AgentCapabilityConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

@Component
public class JvmDiagnosticTool {
    private final JvmProperties properties;
    private final CommandRunner commandRunner;
    private final AgentCapabilityConfigService configService;

    public JvmDiagnosticTool(JvmProperties properties, CommandRunner commandRunner) {
        this(properties, commandRunner, null);
    }

    @Autowired
    public JvmDiagnosticTool(JvmProperties properties, CommandRunner commandRunner,
                             @Nullable AgentCapabilityConfigService configService) {
        this.properties = properties;
        this.commandRunner = commandRunner;
        this.configService = configService;
    }

    public CommandResult collect() {
        JvmProperties activeProperties = activeProperties();
        if (activeProperties.hasMatSummaryFile()) {
            Path matSummaryFile = activeProperties.resolvedMatSummaryFile();
            if (!Files.exists(matSummaryFile)) {
                return new CommandResult(2, "MAT 摘要文件不存在：" + matSummaryFile);
            }
            try {
                return new CommandResult(0, Files.readString(matSummaryFile, StandardCharsets.UTF_8));
            } catch (IOException e) {
                return new CommandResult(1, "读取 MAT 摘要失败：" + e.getMessage());
            }
        }
        if (activeProperties.hasJcmdPid()) {
            return commandRunner.run(List.of("jcmd", activeProperties.jcmdPid(), "GC.class_histogram"), null, Duration.ofSeconds(30));
        }
        return new CommandResult(2, "未配置 JVM/MAT 真实取证入口：jvm.mat-summary-file 或 jvm.jcmd-pid");
    }

    private JvmProperties activeProperties() {
        if (configService == null) {
            return properties;
        }
        return new JvmProperties(
                configService.value("JvmOomAgent", "matSummaryFile", properties.matSummaryFile()),
                configService.value("JvmOomAgent", "jcmdPid", properties.jcmdPid())
        );
    }
}
