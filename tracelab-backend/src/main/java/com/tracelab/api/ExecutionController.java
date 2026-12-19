package com.tracelab.api;

import java.util.List;

import com.tracelab.execution.ExecutionRequest;
import com.tracelab.execution.ExecutionResponse;
import com.tracelab.execution.ExecutionSourceResponse;
import com.tracelab.execution.ExecutionService;
import com.tracelab.trace.TraceEventResponse;
import com.tracelab.trace.TraceEventService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/executions")
public class ExecutionController {
    private final ExecutionService executionService;
    private final TraceEventService traceEventService;

    public ExecutionController(
            ExecutionService executionService,
            TraceEventService traceEventService
    ) {
        this.executionService = executionService;
        this.traceEventService = traceEventService;
    }

    @PostMapping
    public ResponseEntity<ExecutionResponse> execute(
            @Valid @RequestBody ExecutionRequest request,
            Authentication authentication
    ) {
        ExecutionResponse execution = executionService.execute(request, authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(execution);
    }

    @GetMapping
    public List<ExecutionResponse> getAll(Authentication authentication) {
        return executionService.findAll(authentication.getName());
    }

    @GetMapping("/{id}")
    public ExecutionResponse getById(
            @PathVariable Long id,
            Authentication authentication
    ) {
        return executionService.findById(id, authentication.getName());
    }

    @GetMapping("/{id}/source")
    public ExecutionSourceResponse getSource(
            @PathVariable Long id,
            Authentication authentication
    ) {
        return new ExecutionSourceResponse(
                id,
                executionService.findSourceById(id, authentication.getName())
        );
    }

    @GetMapping("/{id}/trace-events")
    public List<TraceEventResponse> getTraceEvents(
            @PathVariable Long id,
            Authentication authentication
    ) {
        return traceEventService.findByExecution(id, authentication.getName());
    }
}
