package com.tracelab.trace;

import java.time.Instant;

import com.tracelab.execution.Execution;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(
        name = "trace_events",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_trace_execution_sequence",
                columnNames = {"execution_id", "sequence_number"}
        ),
        indexes = @Index(
                name = "idx_trace_execution_sequence",
                columnList = "execution_id, sequence_number"
        )
)
public class TraceEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "execution_id", nullable = false)
    private Execution execution;

    @Column(name = "sequence_number", nullable = false)
    private int sequence;

    @Column(name = "line_number")
    private Integer lineNumber;

    @Column(name = "method_name", length = 300)
    private String methodName;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 30)
    private TraceEventType eventType;

    @Column(name = "timestamp", nullable = false, updatable = false)
    private Instant timestamp;

    @Column(name = "variables_json", length = 10000)
    private String variablesJson;

    @Column(name = "call_stack_json", length = 10000)
    private String callStackJson;

    public TraceEvent() {
    }

    public TraceEvent(
            Execution execution,
            int sequence,
            Integer lineNumber,
            String methodName,
            TraceEventType eventType
    ) {
        this(execution, sequence, lineNumber, methodName, eventType, null, null);
    }

    public TraceEvent(
            Execution execution,
            int sequence,
            Integer lineNumber,
            String methodName,
            TraceEventType eventType,
            String variablesJson,
            String callStackJson
    ) {
        this.execution = execution;
        this.sequence = sequence;
        this.lineNumber = lineNumber;
        this.methodName = methodName;
        this.eventType = eventType;
        this.variablesJson = variablesJson;
        this.callStackJson = callStackJson;
    }

    @PrePersist
    void onCreate() {
        if (timestamp == null) {
            timestamp = Instant.now();
        }
    }

    public Long getId() {
        return id;
    }

    public Execution getExecution() {
        return execution;
    }

    public int getSequence() {
        return sequence;
    }

    public Integer getLineNumber() {
        return lineNumber;
    }

    public String getMethodName() {
        return methodName;
    }

    public TraceEventType getEventType() {
        return eventType;
    }

    public Instant getTimestamp() {
        return timestamp;
    }

    public String getVariablesJson() {
        return variablesJson;
    }

    public String getCallStackJson() {
        return callStackJson;
    }
}
