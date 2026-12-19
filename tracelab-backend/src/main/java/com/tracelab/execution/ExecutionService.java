package com.tracelab.execution;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.jdi.AbsentInformationException;
import com.sun.jdi.Bootstrap;
import com.sun.jdi.IncompatibleThreadStateException;
import com.sun.jdi.LocalVariable;
import com.sun.jdi.Location;
import com.sun.jdi.ReferenceType;
import com.sun.jdi.ThreadReference;
import com.sun.jdi.VMDisconnectedException;
import com.sun.jdi.VirtualMachine;
import com.sun.jdi.connect.AttachingConnector;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.ClassPrepareEvent;
import com.sun.jdi.event.Event;
import com.sun.jdi.event.EventSet;
import com.sun.jdi.event.MethodEntryEvent;
import com.sun.jdi.event.MethodExitEvent;
import com.sun.jdi.event.VMDeathEvent;
import com.sun.jdi.event.VMDisconnectEvent;
import com.sun.jdi.event.VMStartEvent;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.ClassPrepareRequest;
import com.sun.jdi.request.MethodEntryRequest;
import com.sun.jdi.request.MethodExitRequest;

import com.tracelab.project.Project;
import com.tracelab.project.ProjectRepository;
import com.tracelab.project.ProjectNotFoundException;
import com.tracelab.user.User;
import com.tracelab.user.UserRepository;
import com.tracelab.trace.TraceEvent;
import com.tracelab.trace.TraceEventRepository;
import com.tracelab.trace.TraceEventType;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExecutionService {
    private static final long EXECUTION_TIMEOUT_SECONDS = 10;
    private static final int MAX_OUTPUT_BYTES = 1024 * 1024;
    private static final Pattern PUBLIC_CLASS =
            Pattern.compile("\\bpublic\\s+(?:final\\s+|abstract\\s+)?class\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern CLASS =
            Pattern.compile("\\b(?:final\\s+|abstract\\s+)?class\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern PACKAGE =
            Pattern.compile("\\bpackage\\s+([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*)\\s*;");

    private final ExecutionRepository executionRepository;
    private final UserRepository userRepository;
    private final ProjectRepository projectRepository;
    private final TraceEventRepository traceEventRepository;

    public ExecutionService(
            ExecutionRepository executionRepository,
            UserRepository userRepository,
            ProjectRepository projectRepository,
            TraceEventRepository traceEventRepository
    ) {
        this.executionRepository = executionRepository;
        this.userRepository = userRepository;
        this.projectRepository = projectRepository;
        this.traceEventRepository = traceEventRepository;
    }

    @Transactional
    public ExecutionResponse execute(ExecutionRequest request, String email) {
        User owner = findOwner(email);
        Project project = resolveProject(request.projectId(), owner);
        Execution execution = executionRepository.save(
                new Execution(request.sourceCode(), ExecutionStatus.EXECUTION_ERROR, owner, project)
        );
        ExecutionResult result = compileAndExecute(request.sourceCode(), execution);
        execution.complete(result.status(), result.stdout(), result.stderr(), result.exitCode());
        return ExecutionResponse.from(executionRepository.save(execution));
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

    private ExecutionResult compileAndExecute(String source, Execution execution) {
        Path tempDirectory = null;
        try {
            tempDirectory = Files.createTempDirectory("tracelab-");
            Path classesDirectory = Files.createDirectory(tempDirectory.resolve("classes"));
            String className = findClassName(source);
            String packageName = findPackageName(source);
            String qualifiedClassName = packageName.isEmpty()
                    ? className
                    : packageName + "." + className;

            Path sourceDirectory = tempDirectory.resolve("src");
            if (!packageName.isEmpty()) {
                sourceDirectory = sourceDirectory.resolve(packageName.replace('.', '/'));
            }
            Files.createDirectories(sourceDirectory);
            Path sourceFile = sourceDirectory.resolve(className + ".java");
            Files.writeString(sourceFile, source, StandardCharsets.UTF_8);

            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            if (compiler == null) {
                return new ExecutionResult(
                        ExecutionStatus.EXECUTION_ERROR,
                        "",
                        "Java compiler is unavailable. Run TraceLab with a JDK.",
                        null
                );
            }

            ByteArrayOutputStream compilerOutput = new ByteArrayOutputStream();
            int compilationExitCode = compiler.run(
                    null,
                    null,
                    compilerOutput,
                    "-g",
                    "-d",
                    classesDirectory.toString(),
                    sourceFile.toString()
            );
            if (compilationExitCode != 0) {
                return new ExecutionResult(
                        ExecutionStatus.COMPILATION_ERROR,
                        "",
                        truncate(compilerOutput.toString(StandardCharsets.UTF_8)),
                        compilationExitCode
                );
            }

            String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            ServerSocket debugSocket = new ServerSocket(
                    0,
                    1,
                    InetAddress.getLoopbackAddress()
            );
            int debugPort = debugSocket.getLocalPort();
            Process process = new ProcessBuilder(
                    javaExecutable,
                    "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:" + debugPort,
                    "-cp",
                    classesDirectory.toString(),
                    qualifiedClassName
            )
                    .redirectErrorStream(false)
                    .start();
            debugSocket.close();

            Executor virtualThreadExecutor = command -> Thread.ofVirtual().start(command);
            CompletableFuture<String> stdoutFuture = CompletableFuture.supplyAsync(
                    () -> readStream(process.getInputStream()),
                    virtualThreadExecutor
            );
            CompletableFuture<String> stderrFuture = CompletableFuture.supplyAsync(
                    () -> readStream(process.getErrorStream()),
                    virtualThreadExecutor
            );

            JdiTraceCollector traceCollector = new JdiTraceCollector(
                    execution,
                    qualifiedClassName,
                    debugPort
            );
            boolean timedOut = traceCollector.collect();
            if (timedOut) {
                process.destroy();
                boolean terminated = process.waitFor(2, TimeUnit.SECONDS);
                if (!terminated) {
                    process.destroyForcibly();
                    process.waitFor();
                }
                stdoutFuture.join();
                stderrFuture.join();
                return new ExecutionResult(
                        ExecutionStatus.TIMED_OUT,
                        stdoutFuture.getNow(""),
                        "Execution exceeded " + EXECUTION_TIMEOUT_SECONDS + " seconds",
                        null
                );
            }

            int exitCode = process.exitValue();
            String stdout = stdoutFuture.join();
            String stderr = stderrFuture.join();
            ExecutionStatus status = exitCode == 0
                    ? ExecutionStatus.SUCCESS
                    : ExecutionStatus.RUNTIME_ERROR;
            return new ExecutionResult(status, stdout, stderr, exitCode);
        } catch (Exception exception) {
            return new ExecutionResult(
                    ExecutionStatus.EXECUTION_ERROR,
                    "",
                    truncate(exception.getMessage() == null ? exception.toString() : exception.getMessage()),
                    null
            );
        } finally {
            if (tempDirectory != null) {
                deleteRecursively(tempDirectory);
            }
        }
    }

    private String findClassName(String source) {
        Matcher publicMatcher = PUBLIC_CLASS.matcher(source);
        if (publicMatcher.find()) {
            return publicMatcher.group(1);
        }
        Matcher classMatcher = CLASS.matcher(source);
        if (classMatcher.find()) {
            return classMatcher.group(1);
        }
        return "Main";
    }

    private String findPackageName(String source) {
        Matcher matcher = PACKAGE.matcher(source);
        return matcher.find() ? matcher.group(1) : "";
    }

    private String readStream(java.io.InputStream input) {
        try (input) {
            byte[] bytes = input.readNBytes(MAX_OUTPUT_BYTES + 1);
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (bytes.length > MAX_OUTPUT_BYTES) {
                text = text.substring(0, MAX_OUTPUT_BYTES) + "\n[output truncated]";
            }
            return text;
        } catch (Exception exception) {
            return "";
        }
    }

    private String truncate(String text) {
        if (text.length() <= MAX_OUTPUT_BYTES) {
            return text;
        }
        return text.substring(0, MAX_OUTPUT_BYTES) + "\n[output truncated]";
    }

    private void deleteRecursively(Path path) {
        try (var paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(current -> {
                try {
                    Files.deleteIfExists(current);
                } catch (Exception ignored) {
                }
            });
        } catch (Exception ignored) {
        }
    }

    private class JdiTraceCollector {
        private final ObjectMapper objectMapper = new ObjectMapper();
        private final Execution execution;
        private final String qualifiedClassName;
        private final int debugPort;
        private int sequence;
        private final Map<String, Map<String, String>> variableSnapshots = new HashMap<>();

        private JdiTraceCollector(
                Execution execution,
                String qualifiedClassName,
                int debugPort
        ) {
            this.execution = execution;
            this.qualifiedClassName = qualifiedClassName;
            this.debugPort = debugPort;
        }

        private boolean collect() {
            VirtualMachine virtualMachine = null;
            boolean timedOut = false;
            boolean programEnded = false;

            try {
                AttachingConnector connector = findSocketAttachConnector();
                Map<String, Connector.Argument> arguments = connector.defaultArguments();
                arguments.get("hostname").setValue("127.0.0.1");
                arguments.get("port").setValue(String.valueOf(debugPort));
                Exception attachFailure = null;
                for (int attempt = 0; attempt < 50 && virtualMachine == null; attempt++) {
                    try {
                        virtualMachine = connector.attach(arguments);
                    } catch (Exception exception) {
                        attachFailure = exception;
                        try {
                            Thread.sleep(100);
                        } catch (InterruptedException interruptedException) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
                if (virtualMachine == null) {
                    throw attachFailure == null
                            ? new IllegalStateException("Unable to attach JDI debugger")
                            : attachFailure;
                }

                ClassPrepareRequest classPrepareRequest =
                        virtualMachine.eventRequestManager().createClassPrepareRequest();
                classPrepareRequest.addClassFilter(qualifiedClassName);
                classPrepareRequest.enable();

                MethodEntryRequest methodEntryRequest =
                        virtualMachine.eventRequestManager().createMethodEntryRequest();
                methodEntryRequest.addClassFilter(qualifiedClassName);
                methodEntryRequest.enable();

                MethodExitRequest methodExitRequest =
                        virtualMachine.eventRequestManager().createMethodExitRequest();
                methodExitRequest.addClassFilter(qualifiedClassName);
                methodExitRequest.enable();

                virtualMachine.resume();
                long deadline = System.nanoTime()
                        + TimeUnit.SECONDS.toNanos(EXECUTION_TIMEOUT_SECONDS);

                while (!programEnded) {
                    long remainingNanos = deadline - System.nanoTime();
                    if (remainingNanos <= 0) {
                        timedOut = true;
                        break;
                    }

                    EventSet eventSet;
                    try {
                        eventSet = virtualMachine.eventQueue().remove(
                                TimeUnit.NANOSECONDS.toMillis(remainingNanos)
                        );
                    } catch (VMDisconnectedException exception) {
                        if (!programEnded) {
                            addEvent(null, null, TraceEventType.PROGRAM_END);
                        }
                        break;
                    }

                    if (eventSet == null) {
                        timedOut = true;
                        break;
                    }

                    for (Event event : eventSet) {
                        if (event instanceof VMStartEvent) {
                            addEvent(null, null, TraceEventType.PROGRAM_START);
                        } else if (event instanceof ClassPrepareEvent classPrepareEvent) {
                            installLineBreakpoints(
                                    virtualMachine,
                                    classPrepareEvent.referenceType()
                            );
                        } else if (event instanceof MethodEntryEvent entryEvent) {
                            Location location = entryEvent.location();
                            CurrentState state = captureCurrentState(entryEvent.thread());
                            addEvent(
                                    location.lineNumber(),
                                    entryEvent.method().name(),
                                    TraceEventType.METHOD_ENTRY,
                                    state.variablesJson(),
                                    state.callStackJson()
                            );
                        } else if (event instanceof MethodExitEvent exitEvent) {
                            Location location = exitEvent.location();
                            CurrentState state = captureCurrentState(exitEvent.thread());
                            addEvent(
                                    location.lineNumber(),
                                    exitEvent.method().name(),
                                    TraceEventType.METHOD_EXIT,
                                    state.variablesJson(),
                                    state.callStackJson()
                            );
                        } else if (event instanceof BreakpointEvent breakpointEvent) {
                            captureLineEvent(breakpointEvent);
                        } else if (event instanceof VMDeathEvent
                                || event instanceof VMDisconnectEvent) {
                            if (!programEnded) {
                                addEvent(null, null, TraceEventType.PROGRAM_END);
                                programEnded = true;
                            }
                        }
                    }
                    eventSet.resume();
                }
            } catch (Exception exception) {
                if (!timedOut) {
                    throw new IllegalStateException(
                            "Unable to collect Java trace: " + exception.getMessage(),
                            exception
                    );
                }
            } finally {
                if (virtualMachine != null) {
                    try {
                        virtualMachine.dispose();
                    } catch (Exception ignored) {
                    }
                }
            }
            return timedOut;
        }

        private AttachingConnector findSocketAttachConnector() {
            for (AttachingConnector connector
                    : Bootstrap.virtualMachineManager().attachingConnectors()) {
                if (connector.name().equals("com.sun.jdi.SocketAttach")) {
                    return connector;
                }
            }
            throw new IllegalStateException("JDI socket attach connector is unavailable");
        }

        private void installLineBreakpoints(
                VirtualMachine virtualMachine,
                ReferenceType referenceType
        ) {
            if (!referenceType.name().equals(qualifiedClassName)) {
                return;
            }

            java.util.Set<String> breakpointLocations = new java.util.HashSet<>();
            referenceType.methods().forEach(method -> {
                if (!method.isAbstract() && method.location() != null) {
                    try {
                        method.allLineLocations().forEach(location -> {
                            if (location.lineNumber() <= 0) {
                                return;
                            }
                            String key = location.method().name() + ":" + location.lineNumber();
                            if (breakpointLocations.add(key)) {
                                BreakpointRequest request =
                                        virtualMachine.eventRequestManager()
                                                .createBreakpointRequest(location);
                                request.enable();
                            }
                        });
                    } catch (AbsentInformationException ignored) {
                    }
                }
            });
        }

        private void captureLineEvent(BreakpointEvent breakpointEvent) {
            Location location = breakpointEvent.location();
            ThreadReference thread = breakpointEvent.thread();
            String methodName = location.method().name();
            CurrentState state = captureCurrentState(thread);
            addEvent(
                    location.lineNumber(),
                    methodName,
                    TraceEventType.LINE_EXECUTED,
                    state.variablesJson(),
                    state.callStackJson()
            );
            captureVariableChanges(thread, methodName, location.lineNumber());
        }

        private void captureVariableChanges(
                ThreadReference thread,
                String methodName,
                int lineNumber
        ) {
            if (!thread.isSuspended()) {
                return;
            }
            try {
                Map<String, String> currentValues = new HashMap<>();
                thread.frames().getFirst().visibleVariables().forEach(variable -> {
                    try {
                        com.sun.jdi.Value value =
                                thread.frames().getFirst().getValue(variable);
                        currentValues.put(variable.name(), value == null ? "null" : value.toString());
                    } catch (Exception ignored) {
                        currentValues.put(variable.name(), "<unavailable>");
                    }
                });

                String snapshotKey = thread.uniqueID() + ":" + methodName;
                Map<String, String> previousValues =
                        variableSnapshots.putIfAbsent(snapshotKey, new HashMap<>(currentValues));
                if (previousValues != null) {
                    boolean changed = false;
                    for (Map.Entry<String, String> variable : currentValues.entrySet()) {
                        String previous = previousValues.get(variable.getKey());
                        if (previous == null || !previous.equals(variable.getValue())) {
                            changed = true;
                            break;
                        }
                    }
                    if (changed) {
                        previousValues.clear();
                        previousValues.putAll(currentValues);
                        CurrentState state = captureCurrentState(thread);
                        addEvent(
                                lineNumber,
                                methodName,
                                TraceEventType.VARIABLE_CHANGED,
                                state.variablesJson(),
                                state.callStackJson()
                        );
                    }
                }
            } catch (AbsentInformationException
                    | IncompatibleThreadStateException
                    | IndexOutOfBoundsException ignored) {
            }
        }

        private void addEvent(
                Integer lineNumber,
                String methodName,
                TraceEventType eventType
        ) {
            addEvent(lineNumber, methodName, eventType, null, null);
        }

        private void addEvent(
                Integer lineNumber,
                String methodName,
                TraceEventType eventType,
                String variablesJson,
                String callStackJson
        ) {
            TraceEvent event = new TraceEvent(
                    execution,
                    sequence++,
                    lineNumber,
                    methodName,
                    eventType,
                    variablesJson,
                    callStackJson
            );
            traceEventRepository.save(event);
        }

        private CurrentState captureCurrentState(ThreadReference thread) {
            Map<String, String> variables = new HashMap<>();
            List<String> callStack = new ArrayList<>();

            if (thread != null && thread.isSuspended()) {
                try {
                    List<com.sun.jdi.StackFrame> stackFrames = thread.frames();
                    for (int index = 0; index < stackFrames.size(); index++) {
                        com.sun.jdi.StackFrame frame = stackFrames.get(index);
                        Location location = frame.location();
                        callStack.add(
                                location.method().name()
                                        + "@" + location.lineNumber()
                        );
                        if (index == 0) {
                            for (LocalVariable variable : frame.visibleVariables()) {
                                try {
                                    com.sun.jdi.Value value = frame.getValue(variable);
                                    variables.put(
                                            variable.name(),
                                            value == null ? "null" : value.toString()
                                    );
                                } catch (Exception ignored) {
                                    variables.put(variable.name(), "<unavailable>");
                                }
                            }
                        }
                    }
                } catch (AbsentInformationException
                        | IncompatibleThreadStateException
                        | IndexOutOfBoundsException ignored) {
                }
            }

            return new CurrentState(
                    toJson(variables),
                    toJson(callStack)
            );
        }

        private String toJson(Object value) {
            try {
                return objectMapper.writeValueAsString(value);
            } catch (Exception exception) {
                return "{}";
            }
        }

        private record CurrentState(
                String variablesJson,
                String callStackJson
        ) {
        }
    }

    private record ExecutionResult(
            ExecutionStatus status,
            String stdout,
            String stderr,
            Integer exitCode
    ) {
    }
}
