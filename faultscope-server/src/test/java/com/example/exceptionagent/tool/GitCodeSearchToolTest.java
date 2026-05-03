package com.example.exceptionagent.tool;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class GitCodeSearchToolTest {

    @TempDir
    Path tempDir;

    @Test
    void fallsBackWhenRepositoryIsNotConfigured() {
        GitCodeSearchTool tool = new GitCodeSearchTool(
                new CodeSearchProperties("", "main", tempDir, 2000, 8),
                new CommandRunner()
        );

        CodeSearchResult result = tool.search("OutOfMemoryError ExportService");

        assertThat(result.real()).isFalse();
        assertThat(result.signals()).contains("code_demo");
    }

    @Test
    void searchesLocalGitRepositoryByKeyword() throws Exception {
        Path repo = tempDir.resolve("source");
        Files.createDirectories(repo.resolve("src/main/java/com/example/export"));
        Files.writeString(repo.resolve("src/main/java/com/example/export/ExportService.java"), """
                package com.example.export;

                class ExportService {
                    ExportTaskResult exportAll() {
                        return new ExportTaskResult(repository.listAll());
                    }
                }
                """);
        CommandRunner runner = new CommandRunner();
        runner.run(java.util.List.of("git", "init"), repo, java.time.Duration.ofSeconds(10));
        runner.run(java.util.List.of("git", "config", "user.email", "test@example.com"), repo, java.time.Duration.ofSeconds(10));
        runner.run(java.util.List.of("git", "config", "user.name", "Test"), repo, java.time.Duration.ofSeconds(10));
        runner.run(java.util.List.of("git", "add", "."), repo, java.time.Duration.ofSeconds(10));
        runner.run(java.util.List.of("git", "commit", "-m", "init"), repo, java.time.Duration.ofSeconds(10));

        GitCodeSearchTool tool = new GitCodeSearchTool(
                new CodeSearchProperties(repo.toUri().toString(), "HEAD", tempDir.resolve("cache"), 2000, 8),
                runner
        );

        CodeSearchResult result = tool.search("java.lang.OutOfMemoryError at ExportService.java");

        assertThat(result.real()).isTrue();
        assertThat(result.excerpt()).contains("ExportService.java");
        assertThat(result.signals()).contains("real_code_search");
    }
}
