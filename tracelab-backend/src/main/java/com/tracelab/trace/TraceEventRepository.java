package com.tracelab.trace;

import java.util.List;

import com.tracelab.execution.Execution;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TraceEventRepository extends JpaRepository<TraceEvent, Long> {
    List<TraceEvent> findByExecutionOrderBySequenceAsc(Execution execution);
}
