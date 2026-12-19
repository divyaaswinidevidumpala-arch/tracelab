package com.tracelab.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.tracelab.project.ProjectRepository;
import com.tracelab.trace.TraceEventRepository;
import com.tracelab.user.User;
import com.tracelab.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ExecutionServiceWorkerFailureTest {
    private static final String EMAIL = "worker-owner@example.com";
    private static final String SOURCE = "public class Main {}";

    @Mock
    private ExecutionRepository executionRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private TraceEventRepository traceEventRepository;

    @Mock
    private ExecutionWorker executionWorker;

    @InjectMocks
    private ExecutionService executionService;

    @BeforeEach
    void setUp() {
        when(userRepository.findByEmailIgnoreCase(EMAIL))
                .thenReturn(Optional.of(new User(EMAIL, "password-hash")));
        when(executionRepository.save(any(Execution.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void persistsWorkerUnavailableAsExecutionError() {
        when(executionWorker.execute(SOURCE))
                .thenReturn(WorkerExecutionResponse.failure("Execution worker unavailable"));

        ExecutionResponse response = executionService.execute(
                new ExecutionRequest(SOURCE, null),
                EMAIL
        );

        assertEquals(ExecutionStatus.EXECUTION_ERROR, response.status());
        assertEquals("Execution worker unavailable", response.stderr());
        verify(executionRepository, times(2)).save(any(Execution.class));
        verify(traceEventRepository).saveAll(List.of());
    }

    @Test
    void persistsWorkerTimeoutAsTimedOutExecution() {
        when(executionWorker.execute(SOURCE)).thenReturn(new WorkerExecutionResponse(
                ExecutionStatus.TIMED_OUT,
                "",
                "Execution worker exceeded 20 seconds",
                null,
                List.of()
        ));

        ExecutionResponse response = executionService.execute(
                new ExecutionRequest(SOURCE, null),
                EMAIL
        );

        assertEquals(ExecutionStatus.TIMED_OUT, response.status());
        assertEquals("Execution worker exceeded 20 seconds", response.stderr());
        verify(executionRepository, times(2)).save(any(Execution.class));
        verify(traceEventRepository).saveAll(List.of());
    }
}
