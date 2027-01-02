package com.tracelab.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

class DockerExecutionWorkerTest {
    @Test
    void startsWorkerWithNetworkFilesystemAndResourceIsolation() {
        DockerExecutionWorker worker = new DockerExecutionWorker(
                JsonMapper.builder().build(),
                "docker",
                "tracelab-java-worker:test"
        );

        List<String> command = worker.commandFor("tracelab-test");

        assertTrue(command.contains("--network=none"));
        assertTrue(command.contains("--read-only"));
        assertTrue(command.contains("--cpus=1"));
        assertTrue(command.contains("--memory=512m"));
        assertTrue(command.contains("--memory-swap=512m"));
        assertTrue(command.contains("--pids-limit=64"));
        assertTrue(command.contains("--user=10001:10001"));
        assertTrue(command.contains("--cap-drop=ALL"));
        assertTrue(command.contains("--security-opt=no-new-privileges:true"));
        assertFalse(command.stream().anyMatch(option ->
                option.startsWith("--security-opt=seccomp=")));
        assertTrue(command.contains("nofile=64:64"));
        assertTrue(command.contains("fsize=16777216:16777216"));
        assertTrue(command.contains("cpu=30:30"));
        assertFalse(command.contains("--privileged"));
        assertFalse(command.contains("--volume"));
        assertFalse(command.contains("-v"));
        assertFalse(command.contains("-p"));
    }

    @Test
    void reportsWorkerRuntimeFailureInsteadOfRunningSourceOnTheApiHost() {
        DockerExecutionWorker worker = new DockerExecutionWorker(
                JsonMapper.builder().build(),
                "tracelab-missing-docker-command",
                "tracelab-java-worker:test"
        );

        WorkerExecutionResponse response = worker.execute("public class Main {}");

        assertEquals(ExecutionStatus.EXECUTION_ERROR, response.status());
        assertTrue(response.stderr().contains("Execution worker unavailable"));
        assertTrue(response.traceEvents().isEmpty());
    }
}
