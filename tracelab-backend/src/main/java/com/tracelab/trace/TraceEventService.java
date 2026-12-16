package com.tracelab.trace;

import java.util.List;

import com.tracelab.execution.Execution;
import com.tracelab.execution.ExecutionNotFoundException;
import com.tracelab.execution.ExecutionRepository;
import com.tracelab.user.User;
import com.tracelab.user.UserRepository;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TraceEventService {
    private final TraceEventRepository traceEventRepository;
    private final ExecutionRepository executionRepository;
    private final UserRepository userRepository;

    public TraceEventService(
            TraceEventRepository traceEventRepository,
            ExecutionRepository executionRepository,
            UserRepository userRepository
    ) {
        this.traceEventRepository = traceEventRepository;
        this.executionRepository = executionRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<TraceEventResponse> findByExecution(Long executionId, String email) {
        Execution execution = findOwnedExecution(executionId, email);
        return traceEventRepository.findByExecutionOrderBySequenceAsc(execution).stream()
                .map(TraceEventResponse::from)
                .toList();
    }

    @Transactional
    public TraceEventResponse addEvent(
            Long executionId,
            int sequence,
            Integer lineNumber,
            String methodName,
            TraceEventType eventType,
            String email
    ) {
        if (sequence < 0) {
            throw new IllegalArgumentException("Trace sequence must be zero or greater");
        }
        if (eventType == null) {
            throw new IllegalArgumentException("Trace event type is required");
        }
        Execution execution = findOwnedExecution(executionId, email);
        TraceEvent event = traceEventRepository.save(
                new TraceEvent(execution, sequence, lineNumber, methodName, eventType)
        );
        return TraceEventResponse.from(event);
    }

    private Execution findOwnedExecution(Long executionId, String email) {
        User owner = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("Authenticated user was not found"));
        return executionRepository.findByIdAndOwner(executionId, owner)
                .orElseThrow(ExecutionNotFoundException::new);
    }
}
