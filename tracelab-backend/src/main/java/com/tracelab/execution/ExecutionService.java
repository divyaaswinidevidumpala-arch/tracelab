package com.tracelab.execution;

import java.util.List;

import com.tracelab.project.Project;
import com.tracelab.project.ProjectNotFoundException;
import com.tracelab.project.ProjectRepository;
import com.tracelab.trace.TraceEvent;
import com.tracelab.trace.TraceEventRepository;
import com.tracelab.user.User;
import com.tracelab.user.UserRepository;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExecutionService {
    private final ExecutionRepository executionRepository;
    private final UserRepository userRepository;
    private final ProjectRepository projectRepository;
    private final TraceEventRepository traceEventRepository;
    private final ExecutionWorker executionWorker;

    public ExecutionService(
            ExecutionRepository executionRepository,
            UserRepository userRepository,
            ProjectRepository projectRepository,
            TraceEventRepository traceEventRepository,
            ExecutionWorker executionWorker
    ) {
        this.executionRepository = executionRepository;
        this.userRepository = userRepository;
        this.projectRepository = projectRepository;
        this.traceEventRepository = traceEventRepository;
        this.executionWorker = executionWorker;
    }

    @Transactional
    public ExecutionResponse execute(ExecutionRequest request, String email) {
        User owner = findOwner(email);
        Project project = resolveProject(request.projectId(), owner);
        Execution execution = executionRepository.save(
                new Execution(request.sourceCode(), ExecutionStatus.EXECUTION_ERROR, owner, project)
        );

        WorkerExecutionResponse result = executionWorker.execute(request.sourceCode());
        if (result == null
                || result.status() == null
                || result.stdout() == null
                || result.stderr() == null
                || result.traceEvents() == null
                || !hasValidTraceSequence(result.traceEvents())) {
            result = WorkerExecutionResponse.failure("Execution worker returned an invalid response");
        }

        execution.complete(result.status(), result.stdout(), result.stderr(), result.exitCode());
        Execution savedExecution = executionRepository.save(execution);
        List<TraceEvent> traceEvents = result.traceEvents().stream()
                .map(event -> new TraceEvent(
                        savedExecution,
                        event.sequence(),
                        event.lineNumber(),
                        event.methodName(),
                        event.eventType(),
                        event.variablesJson(),
                        event.callStackJson()
                ))
                .toList();
        traceEventRepository.saveAll(traceEvents);
        return ExecutionResponse.from(savedExecution);
    }

    private boolean hasValidTraceSequence(List<WorkerTraceEvent> traceEvents) {
        for (int index = 0; index < traceEvents.size(); index++) {
            WorkerTraceEvent event = traceEvents.get(index);
            if (event == null || event.sequence() != index || event.eventType() == null) {
                return false;
            }
        }
        return true;
    }

    @Transactional(readOnly = true)
    public List<ExecutionResponse> findAll(String email) {
        User owner = findOwner(email);
        return executionRepository.findByOwnerOrderByStartedAtDesc(owner).stream()
                .map(ExecutionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public ExecutionResponse findById(Long id, String email) {
        User owner = findOwner(email);
        Execution execution = executionRepository.findByIdAndOwner(id, owner)
                .orElseThrow(ExecutionNotFoundException::new);
        return ExecutionResponse.from(execution);
    }

    @Transactional(readOnly = true)
    public String findSourceById(Long id, String email) {
        User owner = findOwner(email);
        return executionRepository.findByIdAndOwner(id, owner)
                .orElseThrow(ExecutionNotFoundException::new)
                .getSourceCode();
    }

    private Project resolveProject(Long projectId, User owner) {
        if (projectId == null) {
            return null;
        }
        return projectRepository.findByIdAndOwner(projectId, owner)
                .orElseThrow(ProjectNotFoundException::new);
    }

    private User findOwner(String email) {
        return userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("Authenticated user was not found"));
    }
}
