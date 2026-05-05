package com.example.exceptionagent.tool;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeSearchToolTest {

    @TempDir
    Path tempDir;

    @Test
    void prioritizesDiagnosticTermsOverTimestampAndServiceNoise() throws Exception {
        Files.writeString(tempDir.resolve("java-resource-lifecycle-faults.md"), """
                # Java 资源生命周期类故障知识

                ## 连接池 abandon / leak detection

                常见候选根因：
                - 代码获取资源后未在正常路径或异常路径释放，例如 JDBC Connection、Statement、ResultSet。
                - 资源会释放，但业务逻辑、SQL、外部调用、锁等待或同步阻塞导致持有时间超过连接池阈值。
                """);
        KnowledgeSearchTool tool = new KnowledgeSearchTool(new KnowledgeProperties(tempDir.toString(), 10, 12000));

        CommandResult result = tool.search("""
                用户输入：
                2026-05-03T20:23:31.007+08:00 ERROR 52812 --- [faultscope-demo-service] [troy-2066315072]
                com.alibaba.druid.pool.DruidDataSource   : abandon connection, owner thread: http-nio-8090-exec-1, open stackTrace
                at com.alibaba.druid.pool.DruidDataSource.getConnection(DruidDataSource.java:1352)
                at com.example.order.OrderService.resetDemoData(OrderService.java:32)

                EvidenceBoard：
                - [InputAgent/input/NEUTRAL] signals=[connection_pool_abandoned, traceId]
                """);

        assertThat(result.success()).isTrue();
        assertThat(result.output())
                .contains("java-resource-lifecycle-faults.md")
                .contains("连接池 abandon")
                .doesNotContain("未命中关键词");
    }
}
