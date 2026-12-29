package com.tracelab.execution.worker;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import tools.jackson.databind.json.JsonMapper;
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

import com.tracelab.execution.ExecutionStatus;
import com.tracelab.execution.WorkerExecutionRequest;
import com.tracelab.execution.WorkerExecutionResponse;
import com.tracelab.execution.WorkerTraceEvent;
import com.tracelab.trace.TraceEventType;

public final class ExecutionWorkerMain {
    private static final long PROGRAM_TIMEOUT_SECONDS = 10;
    private static final int MAX_OUTPUT_BYTES = 1024 * 1024;
    private static final int MAX_TRACE_EVENTS = 1_000;
    private static final Pattern PUBLIC_CLASS =
            Pattern.compile("\\bpublic\\s+(?:final\\s+|abstract\\s+)?class\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern CLASS =
            Pattern.compile("\\b(?:final\\s+|abstract\\s+)?class\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern PACKAGE =
            Pattern.compile("\\bpackage\\s+([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)*)\\s*;");
    private static final JsonMapper OBJECT_MAPPER = JsonMapper.builder().build();

    private ExecutionWorkerMain() {
    }

    public static void main(String[] args) throws Exception {
        run(System.in, System.out);
    }

    static void run(InputStream input, OutputStream output) throws Exception {
        WorkerExecutionResponse response;
        try {
            byte[] request = input.readNBytes(400_001);
            if (request.length > 400_000) {
                response = WorkerExecutionResponse.failure("Source request exceeds the worker limit");
            } else {
                WorkerExecutionRequest workerRequest = OBJECT_MAPPER.readValue(
                        request,
                        WorkerExecutionRequest.class
                );
                response = executeSource(workerRequest.sourceCode());
            }
        } catch (Exception exception) {
            response = WorkerExecutionResponse.failure(errorMessage(exception));
        }
        output.write(OBJECT_MAPPER.writeValueAsBytes(response));
        output.flush();
    }

    public static WorkerExecutionResponse executeSource(String source) {
        Path temporaryDirectory = null;
        Process program = null;
        try {
            temporaryDirectory = Files.createTempDirectory("tracelab-");
            Path classesDirectory = Files.createDirectory(temporaryDirectory.resolve("classes"));
            String className = findClassName(source);
            String packageName = findPackageName(source);
            String qualifiedClassName = packageName.isEmpty()
                    ? className
                    : packageName + "." + className;

            Path sourceDirectory = temporaryDirectory.resolve("src");
            if (!packageName.isEmpty()) {
                sourceDirectory = sourceDirectory.resolve(packageName.replace('.', '/'));
            }
            Files.createDirectories(sourceDirectory);
            Path sourceFile = sourceDirectory.resolve(className + ".java");
            Files.writeString(sourceFile, source, StandardCharsets.UTF_8);

            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            if (compiler == null) {
                return WorkerExecutionResponse.failure("Java compiler is unavailable in the worker image");
            }

            ByteArrayOutputStream compilerOutput = new ByteArrayOutputStream();
            int compilationExitCode = compiler.run(
                    null,
                    null,
                    compilerOutput,
                    "-g",
                    "-proc:none",
                    "-classpath",
                    classesDirectory.toString(),
                    "-d",
                    classesDirectory.toString(),
                    sourceFile.toString()
            );
            if (compilationExitCode != 0) {
                return new WorkerExecutionResponse(
                        ExecutionStatus.COMPILATION_ERROR,
                        "",
                        truncate(compilerOutput.toString(StandardCharsets.UTF_8)),
                        compilationExitCode,
                        List.of()
                );
            }

            int debugPort;
            try (ServerSocket debugSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
                debugPort = debugSocket.getLocalPort();
            }

            String javaExecutable = Path.of(
                    System.getProperty("java.home"),
                    "bin",
                    "java"
            ).toString();
            program = new ProcessBuilder(
                    javaExecutable,
                    "-Xmx128m",
                    "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:" + debugPort,
                    "-cp",
                    classesDirectory.toString(),
                    qualifiedClassName
            ).redirectErrorStream(false).start();

            Process startedProgram = program;
            Executor virtualThreadExecutor = command -> Thread.ofVirtual().start(command);
            CompletableFuture<String> stdoutFuture = CompletableFuture.supplyAsync(
                    () -> readStream(programStream(startedProgram, true)),
                    virtualThreadExecutor
            );
            CompletableFuture<String> stderrFuture = CompletableFuture.supplyAsync(
                    () -> readStream(programStream(startedProgram, false)),
                    virtualThreadExecutor
            );
            JdiTraceCollector collector = new JdiTraceCollector(qualifiedClassName, debugPort);
            if (collector.collect()) {
                stopProcess(program);
                String stdout;
                String timeoutMessage = "Execution exceeded " + PROGRAM_TIMEOUT_SECONDS + " seconds";
                try {
                    stdout = stdoutFuture.join();
                } catch (CompletionException exception) {
                    stdout = "";
                    timeoutMessage += "; " + errorMessage(exception);
                }
                return new WorkerExecutionResponse(
                        ExecutionStatus.TIMED_OUT,
                        stdout,
                        timeoutMessage,
                        null,
                        collector.events()
                );
            }

            if (!program.waitFor(2, TimeUnit.SECONDS)) {
                stopProcess(program);
                return WorkerExecutionResponse.failure("Execution worker could not stop the Java process");
            }
            int exitCode = program.exitValue();
            String stdout = stdoutFuture.join();
            String stderr = stderrFuture.join();
            return new WorkerExecutionResponse(
                    exitCode == 0 ? ExecutionStatus.SUCCESS : ExecutionStatus.RUNTIME_ERROR,
                    stdout,
                    stderr,
                    exitCode,
                    collector.events()
            );
        } catch (Exception exception) {
            if (program != null) {
                stopProcess(program);
            }
            return WorkerExecutionResponse.failure(errorMessage(exception));
        } finally {
            if (temporaryDirectory != null) {
                deleteRecursively(temporaryDirectory);
            }
        }
    }

    private static InputStream programStream(Process process, boolean stdout) {
        return stdout ? process.getInputStream() : process.getErrorStream();
    }

    private static void stopProcess(Process process) {
        process.destroy();
        try {
            if (!process.waitFor(1, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static String findClassName(String source) {
        Matcher publicMatcher = PUBLIC_CLASS.matcher(source);
        if (publicMatcher.find()) return publicMatcher.group(1);
        Matcher classMatcher = CLASS.matcher(source);
        if (classMatcher.find()) return classMatcher.group(1);
        return "Main";
    }

    private static String findPackageName(String source) {
        Matcher matcher = PACKAGE.matcher(source);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String readStream(InputStream input) {
        try (input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            boolean truncated = false;
            int count;
            while ((count = input.read(buffer)) != -1) {
                int remaining = MAX_OUTPUT_BYTES - output.size();
                if (remaining > 0) output.write(buffer, 0, Math.min(remaining, count));
                if (count > remaining) truncated = true;
            }
            String text = output.toString(StandardCharsets.UTF_8);
            return truncated ? text + "\n[output truncated]" : text;
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to read Java process output", exception);
        }
    }

    private static String truncate(String text) {
        if (text.length() <= MAX_OUTPUT_BYTES) return text;
        return text.substring(0, MAX_OUTPUT_BYTES) + "\n[output truncated]";
    }

    private static String errorMessage(Exception exception) {
        return truncate(exception.getMessage() == null
                ? exception.toString()
                : exception.getMessage());
    }

    private static void deleteRecursively(Path path) {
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

    private static final class JdiTraceCollector {
        private final String qualifiedClassName;
        private final int debugPort;
        private final List<WorkerTraceEvent> events = new ArrayList<>();
        private final Map<String, Map<String, String>> variableSnapshots = new HashMap<>();
        private int sequence;

        private JdiTraceCollector(String qualifiedClassName, int debugPort) {
            this.qualifiedClassName = qualifiedClassName;
            this.debugPort = debugPort;
        }

        private List<WorkerTraceEvent> events() {
            return List.copyOf(events);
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
                        Thread.sleep(100);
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
                        + TimeUnit.SECONDS.toNanos(PROGRAM_TIMEOUT_SECONDS);
                while (!programEnded) {
                    long remainingNanos = deadline - System.nanoTime();
                    if (remainingNanos <= 0) {
                        timedOut = true;
                        break;
                    }
                    EventSet eventSet;
                    try {
                        eventSet = virtualMachine.eventQueue().remove(
                                Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNanos))
                        );
                    } catch (VMDisconnectedException exception) {
                        if (!programEnded) addEvent(null, null, TraceEventType.PROGRAM_END);
                        break;
                    }
                    if (eventSet == null) {
                        timedOut = true;
                        break;
                    }
                    for (Event event : eventSet) {
                        if (event instanceof VMStartEvent) {
                            addEvent(null, null, TraceEventType.PROGRAM_START);
                        } else if (event instanceof ClassPrepareEvent prepareEvent) {
                            installLineBreakpoints(virtualMachine, prepareEvent.referenceType());
                        } else if (event instanceof MethodEntryEvent entryEvent) {
                            Location location = entryEvent.location();
                            CurrentState state = captureCurrentState(entryEvent.thread());
                            addEvent(
                                    location.lineNumber(),
                                    entryEvent.method().name(),
                                    TraceEventType.METHOD_ENTRY,
                                    state
                            );
                        } else if (event instanceof MethodExitEvent exitEvent) {
                            Location location = exitEvent.location();
                            addEvent(
                                    location.lineNumber(),
                                    exitEvent.method().name(),
                                    TraceEventType.METHOD_EXIT,
                                    captureCurrentState(exitEvent.thread())
                            );
                        } else if (event instanceof BreakpointEvent breakpointEvent) {
                            captureLineEvent(breakpointEvent);
                        } else if (event instanceof VMDeathEvent || event instanceof VMDisconnectEvent) {
                            if (!programEnded) addEvent(null, null, TraceEventType.PROGRAM_END);
                            programEnded = true;
                        }
                    }
                    eventSet.resume();
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Trace collection was interrupted", exception);
            } catch (Exception exception) {
                if (!timedOut) {
                    throw new IllegalStateException(
                            "Unable to collect Java trace: " + errorMessage(exception),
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
                if (connector.name().equals("com.sun.jdi.SocketAttach")) return connector;
            }
            throw new IllegalStateException("JDI socket attach connector is unavailable");
        }

        private void installLineBreakpoints(
                VirtualMachine virtualMachine,
                ReferenceType referenceType
        ) {
            if (!referenceType.name().equals(qualifiedClassName)) return;
            Set<String> breakpointLocations = new java.util.HashSet<>();
            referenceType.methods().forEach(method -> {
                if (method.isAbstract() || method.location() == null) return;
                try {
                    method.allLineLocations().forEach(location -> {
                        if (location.lineNumber() <= 0) return;
                        String key = location.method().name() + ":" + location.lineNumber();
                        if (breakpointLocations.add(key)) {
                            BreakpointRequest request = virtualMachine.eventRequestManager()
                                    .createBreakpointRequest(location);
                            request.enable();
                        }
                    });
                } catch (AbsentInformationException ignored) {
                }
            });
        }

        private void captureLineEvent(BreakpointEvent breakpointEvent) {
            Location location = breakpointEvent.location();
            ThreadReference thread = breakpointEvent.thread();
            CurrentState state = captureCurrentState(thread);
            addEvent(
                    location.lineNumber(),
                    location.method().name(),
                    TraceEventType.LINE_EXECUTED,
                    state
            );
            captureVariableChanges(thread, location.method().name(), location.lineNumber());
        }

        private void captureVariableChanges(ThreadReference thread, String methodName, int lineNumber) {
            if (!thread.isSuspended()) return;
            try {
                Map<String, String> currentValues = new HashMap<>();
                var frame = thread.frames().getFirst();
                frame.visibleVariables().forEach(variable -> {
                    try {
                        com.sun.jdi.Value value = frame.getValue(variable);
                        currentValues.put(variable.name(), value == null ? "null" : value.toString());
                    } catch (Exception exception) {
                        currentValues.put(variable.name(), "<unavailable>");
                    }
                });
                String key = thread.uniqueID() + ":" + methodName;
                Map<String, String> previousValues =
                        variableSnapshots.putIfAbsent(key, new HashMap<>(currentValues));
                if (previousValues != null && !previousValues.equals(currentValues)) {
                    previousValues.clear();
                    previousValues.putAll(currentValues);
                    addEvent(
                            lineNumber,
                            methodName,
                            TraceEventType.VARIABLE_CHANGED,
                            captureCurrentState(thread)
                    );
                }
            } catch (AbsentInformationException
                    | IncompatibleThreadStateException
                    | IndexOutOfBoundsException ignored) {
            }
        }

        private void addEvent(Integer line, String method, TraceEventType type) {
            addEvent(line, method, type, new CurrentState("{}", "[]"));
        }

        private void addEvent(Integer line, String method, TraceEventType type, CurrentState state) {
            if (events.size() >= MAX_TRACE_EVENTS) return;
            events.add(new WorkerTraceEvent(
                    sequence++,
                    line,
                    method,
                    type,
                    state.variablesJson(),
                    state.callStackJson()
            ));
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
                        callStack.add(location.method().name() + "@" + location.lineNumber());
                        if (index == 0) {
                            for (LocalVariable variable : frame.visibleVariables()) {
                                try {
                                    com.sun.jdi.Value value = frame.getValue(variable);
                                    variables.put(
                                            variable.name(),
                                            value == null ? "null" : value.toString()
                                    );
                                } catch (Exception exception) {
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
            try {
                return new CurrentState(
                        OBJECT_MAPPER.writeValueAsString(variables),
                        OBJECT_MAPPER.writeValueAsString(callStack)
                );
            } catch (Exception exception) {
                throw new IllegalStateException("Unable to serialize trace snapshot", exception);
            }
        }
    }

    private record CurrentState(String variablesJson, String callStackJson) {
    }
}
