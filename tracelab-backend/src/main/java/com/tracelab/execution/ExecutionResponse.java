package com.tracelab.execution;

import java.time.Instant;

public record ExecutionResponse(
        Long id,
        ExecutionStatus status,
        String stdout,
        String stderr,
        Integer exitCode,
        Instant startedAt,
        Instant completedAt,
        Long projectId
) {
    public static ExecutionResponse from(Execution execution) {
        return new ExecutionResponse(
                execution.getId(),
                execution.getStatus(),
                execution.getStdout(),
                execution.getStderr(),
                execution.getExitCode(),
                execution.getStartedAt(),
                execution.getCompletedAt(),
                execution.getProject() == null ? null : execution.getProject().getId()
        );
    }
}
