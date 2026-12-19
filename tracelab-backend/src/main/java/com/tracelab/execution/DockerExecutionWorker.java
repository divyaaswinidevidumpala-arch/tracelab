package com.tracelab.execution;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DockerExecutionWorker implements ExecutionWorker {
    private static final long WORKER_TIMEOUT_SECONDS = 20;
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_DIAGNOSTIC_BYTES = 64 * 1024;
    private static final Semaphore WORKER_SLOTS = new Semaphore(2);

    private final ObjectMapper objectMapper;
    private final String dockerCommand;
    private final String workerImage;

    public DockerExecutionWorker(
            ObjectMapper objectMapper,
            @Value("${tracelab.execution.worker.docker-command:docker}") String dockerCommand,
            @Value("${tracelab.execution.worker.image:tracelab-java-worker:dev}") String workerImage
    ) {
        this.objectMapper = objectMapper;
        this.dockerCommand = dockerCommand;
        this.workerImage = workerImage;
    }

    @Override
    public WorkerExecutionResponse execute(String sourceCode) {
        if (!WORKER_SLOTS.tryAcquire()) {
            return WorkerExecutionResponse.failure(
                    "Execution worker capacity is full; retry the request"
            );
        }
        String containerName = "tracelab-" + UUID.randomUUID().toString().replace("-", "");
        Process workerProcess = null;
        try {
            workerProcess = new ProcessBuilder(commandFor(containerName)).start();
            Process startedProcess = workerProcess;
            java.util.concurrent.Executor outputExecutor =
                    command -> Thread.ofVirtual().start(command);
            CompletableFuture<CapturedOutput> stdout = CompletableFuture.supplyAsync(
                    () -> readBounded(workerProcessStream(startedProcess, true), MAX_RESPONSE_BYTES),
                    outputExecutor
            );
            CompletableFuture<CapturedOutput> stderr = CompletableFuture.supplyAsync(
                    () -> readBounded(workerProcessStream(startedProcess, false), MAX_DIAGNOSTIC_BYTES),
                    outputExecutor
            );

            byte[] request = objectMapper.writeValueAsBytes(new WorkerExecutionRequest(sourceCode));
            workerProcess.getOutputStream().write(request);
            workerProcess.getOutputStream().close();

            if (!workerProcess.waitFor(WORKER_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                String cleanupFailure = stopContainer(containerName);
                workerProcess.destroyForcibly();
                workerProcess.waitFor(2, TimeUnit.SECONDS);
                String message = "Execution worker exceeded " + WORKER_TIMEOUT_SECONDS + " seconds";
                if (!cleanupFailure.isEmpty()) message += "; " + cleanupFailure;
                return new WorkerExecutionResponse(
                        ExecutionStatus.TIMED_OUT,
                        "",
                        message,
                        null,
                        List.of()
                );
            }

            CapturedOutput responseOutput = stdout.join();
            CapturedOutput diagnosticOutput = stderr.join();
            if (responseOutput.truncated()) {
                return WorkerExecutionResponse.failure("Execution worker response exceeded the size limit");
            }
            if (workerProcess.exitValue() != 0) {
                String diagnostic = diagnosticOutput.text().isBlank()
                        ? "worker exited with code " + workerProcess.exitValue()
                        : diagnosticOutput.text();
                return WorkerExecutionResponse.failure(
                        "Execution worker failed: " + diagnostic
                );
            }

            return objectMapper.readValue(
                    responseOutput.text(),
                    WorkerExecutionResponse.class
            );
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            String cleanupFailure = stopContainer(containerName);
            return WorkerExecutionResponse.failure(
                    "Execution worker request was interrupted"
                            + (cleanupFailure.isEmpty() ? "" : "; " + cleanupFailure)
            );
        } catch (Exception exception) {
            String cleanupFailure = stopContainer(containerName);
            String message = exception.getMessage() == null
                    ? exception.toString()
                    : exception.getMessage();
            return WorkerExecutionResponse.failure(
                    "Execution worker unavailable: " + message
                            + (cleanupFailure.isEmpty() ? "" : "; " + cleanupFailure)
            );
        } finally {
            if (workerProcess != null && workerProcess.isAlive()) {
                workerProcess.destroyForcibly();
            }
            WORKER_SLOTS.release();
        }
    }

    List<String> commandFor(String containerName) {
        List<String> command = new ArrayList<>(List.of(
                dockerCommand,
                "run",
                "--rm",
                "--pull=never",
                "--init",
                "--interactive",
                "--name",
                containerName,
                "--network=none",
                "--cpus=1",
                "--memory=512m",
                "--memory-swap=512m",
                "--pids-limit=64",
                "--read-only",
                "--tmpfs",
                "/tmp:rw,nosuid,nodev,size=64m,mode=1777",
                "--user=10001:10001",
                "--cap-drop=ALL",
                "--security-opt=no-new-privileges:true",
                "--security-opt=seccomp=default",
                "--ulimit",
                "nofile=64:64",
                "--ulimit",
                "fsize=16777216:16777216",
                "--ulimit",
                "cpu=15:15",
                "--stop-timeout=1",
                "--workdir=/tmp",
                workerImage
        ));
        return List.copyOf(command);
    }

    private InputStream workerProcessStream(Process process, boolean stdout) {
        return stdout ? process.getInputStream() : process.getErrorStream();
    }

    private CapturedOutput readBounded(InputStream input, int maximumBytes) {
        try (input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            boolean truncated = false;
            int count;
            while ((count = input.read(buffer)) != -1) {
                int remaining = maximumBytes - output.size();
                if (remaining > 0) {
                    output.write(buffer, 0, Math.min(remaining, count));
                }
                if (count > remaining) truncated = true;
            }
            return new CapturedOutput(
                    output.toString(StandardCharsets.UTF_8),
                    truncated
            );
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to read worker output", exception);
        }
    }

    private String stopContainer(String containerName) {
        try {
            Process kill = new ProcessBuilder(dockerCommand, "kill", containerName).start();
            if (!kill.waitFor(3, TimeUnit.SECONDS)) {
                kill.destroyForcibly();
                return "worker container kill timed out";
            }
            Process remove = new ProcessBuilder(dockerCommand, "rm", "--force", containerName).start();
            if (!remove.waitFor(3, TimeUnit.SECONDS)) {
                remove.destroyForcibly();
                return "worker container cleanup timed out";
            }
            if (remove.exitValue() != 0) {
                String message = readBounded(remove.getErrorStream(), 2048).text().trim();
                if (!message.contains("No such container")) {
                    return "worker container cleanup failed"
                            + (message.isEmpty() ? "" : ": " + message);
                }
            }
            return "";
        } catch (Exception exception) {
            return "worker container cleanup failed: "
                    + (exception.getMessage() == null ? exception.toString() : exception.getMessage());
        }
    }

    private record CapturedOutput(String text, boolean truncated) {
    }
}
