package com.tracelab.execution;

import com.tracelab.trace.TraceEventType;

public record WorkerTraceEvent(
        int sequence,
        Integer lineNumber,
        String methodName,
        TraceEventType eventType,
        String variablesJson,
        String callStackJson
) {
}
