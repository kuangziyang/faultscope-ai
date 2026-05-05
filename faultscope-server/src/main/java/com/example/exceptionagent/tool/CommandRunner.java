package com.example.exceptionagent.tool;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Component
public class CommandRunner {
    private final List<Path> additionalExecutableDirs;

    public CommandRunner() {
        this(defaultExecutableDirs());
    }

    CommandRunner(List<Path> additionalExecutableDirs) {
        this.additionalExecutableDirs = List.copyOf(additionalExecutableDirs);
    }

    public CommandResult run(List<String> command, Path workDir, Duration timeout) {
        ProcessBuilder builder = new ProcessBuilder(resolveCommand(command));
        if (workDir != null) {
            builder.directory(workDir.toFile());
        }
        builder.redirectErrorStream(true);
        try {
            Process process = builder.start();
            boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new CommandResult(124, "命令执行超时");
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return new CommandResult(process.exitValue(), truncate(output));
        } catch (IOException e) {
            return new CommandResult(127, "命令执行失败：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CommandResult(130, "命令执行被中断");
        }
    }

    private List<String> resolveCommand(List<String> command) {
        if (command == null || command.isEmpty()) {
            return command;
        }
        String executable = command.getFirst();
        if (executable.contains("/") || executable.contains("\\")) {
            return command;
        }
        Path resolved = resolveExecutable(executable);
        if (resolved == null) {
            return command;
        }
        List<String> resolvedCommand = new ArrayList<>(command);
        resolvedCommand.set(0, resolved.toString());
        return resolvedCommand;
    }

    private Path resolveExecutable(String executable) {
        for (Path dir : executableDirs()) {
            Path candidate = dir.resolve(executable);
            if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private List<Path> executableDirs() {
        Set<Path> dirs = new LinkedHashSet<>();
        String path = System.getenv("PATH");
        if (path != null && !path.isBlank()) {
            for (String entry : path.split(java.io.File.pathSeparator)) {
                if (!entry.isBlank()) {
                    dirs.add(Path.of(entry));
                }
            }
        }
        dirs.addAll(additionalExecutableDirs);
        return dirs.stream().toList();
    }

    private static List<Path> defaultExecutableDirs() {
        return List.of(
                Path.of("/Applications/Codex.app/Contents/Resources"),
                Path.of("/opt/homebrew/bin"),
                Path.of("/usr/local/bin"),
                Path.of("/usr/bin"),
                Path.of("/bin")
        );
    }

    private String truncate(String output) {
        if (output.length() <= 16_384) {
            return output;
        }
        return output.substring(0, 16_384) + "\n...输出已截断...";
    }
}
