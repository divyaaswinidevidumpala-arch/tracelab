package com.tracelab.execution;

public class ExecutionNotFoundException extends RuntimeException {
    public ExecutionNotFoundException() {
        super("Execution not found");
    }
}
