package com.tracelab.execution;

public interface ExecutionWorker {
    WorkerExecutionResponse execute(String sourceCode);
}
