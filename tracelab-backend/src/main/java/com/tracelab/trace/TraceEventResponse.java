package com.tracelab.trace;

import java.time.Instant;

public record TraceEventResponse(
        Long id,
        Long executionId,
        int sequence,
        Integer lineNumber,
        String methodName,
        TraceEventType eventType,
        Instant timestamp,
        String variablesJson,
        String callStackJson
) {
    public static TraceEventResponse from(TraceEvent event) {
        return new TraceEventResponse(
                event.getId(),
                event.getExecution().getId(),
                event.getSequence(),
                event.getLineNumber(),
                event.getMethodName(),
                event.getEventType(),
                event.getTimestamp(),
                event.getVariablesJson(),
                event.getCallStackJson()
        );
    }
}
