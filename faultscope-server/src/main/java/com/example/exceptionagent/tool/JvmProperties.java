package com.example.exceptionagent.tool;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "jvm")
public record JvmProperties(
        String matSummaryFile,
        String jcmdPid
) {
    public boolean hasMatSummaryFile() {
        return matSummaryFile != null && !matSummaryFile.isBlank();
    }

    public Path resolvedMatSummaryFile() {
        return Path.of(matSummaryFile);
    }

    public boolean hasJcmdPid() {
        return jcmdPid != null && !jcmdPid.isBlank();
    }
}
