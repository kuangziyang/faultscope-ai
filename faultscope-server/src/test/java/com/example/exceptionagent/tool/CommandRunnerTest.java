package com.example.exceptionagent.tool;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CommandRunnerTest {
    @TempDir
    Path tempDir;

    @Test
    void resolvesExecutableFromAdditionalSearchDirectories() throws Exception {
        Path bin = tempDir.resolve("bin");
        Files.createDirectories(bin);
        Path executable = bin.resolve("fake-rg");
        Files.writeString(executable, """
                #!/bin/sh
                echo resolved-from-extra-dir "$@"
                """);
        executable.toFile().setExecutable(true);

        CommandResult result = new CommandRunner(List.of(bin))
                .run(List.of("fake-rg", "-n", "OrderService", "."), tempDir, Duration.ofSeconds(5));

        assertThat(result.success()).isTrue();
        assertThat(result.output()).contains("resolved-from-extra-dir -n OrderService .");
    }
}
