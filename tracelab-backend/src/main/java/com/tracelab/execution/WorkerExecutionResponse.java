package com.tracelab.execution;

import java.util.List;

public record WorkerExecutionResponse(
        ExecutionStatus status,
        String stdout,
        String stderr,
        Integer exitCode,
        List<WorkerTraceEvent> traceEvents
) {
    public static WorkerExecutionResponse failure(String message) {
        return new WorkerExecutionResponse(
                ExecutionStatus.EXECUTION_ERROR,
                "",
                message,
                null,
                List.of()
        );
    }
}
