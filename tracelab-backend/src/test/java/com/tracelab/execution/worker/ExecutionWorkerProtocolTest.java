package com.tracelab.execution.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import tools.jackson.databind.json.JsonMapper;
import com.tracelab.execution.ExecutionStatus;
import com.tracelab.execution.WorkerExecutionRequest;
import com.tracelab.execution.WorkerExecutionResponse;
import org.junit.jupiter.api.Test;

class ExecutionWorkerProtocolTest {
    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @Test
    void acceptsSourceAndReturnsExecutionAndJdiEventsAsJson() throws Exception {
        byte[] request = objectMapper.writeValueAsBytes(new WorkerExecutionRequest("""
                public class Main {
                    public static void main(String[] args) {
                        int value = 42;
                        System.out.println(value);
                    }
                }
                """));
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        ExecutionWorkerMain.run(new ByteArrayInputStream(request), output);

        WorkerExecutionResponse response = objectMapper.readValue(
                output.toByteArray(),
                WorkerExecutionResponse.class
        );
        assertEquals(ExecutionStatus.SUCCESS, response.status());
        assertTrue(response.stdout().contains("42"));
        assertTrue(response.traceEvents().stream().anyMatch(event ->
                event.variablesJson().contains("\"value\":\"42\"")));
    }

    @Test
    void returnsCompileFailureWithoutStartingProgram() throws Exception {
        byte[] request = objectMapper.writeValueAsBytes(
                new WorkerExecutionRequest("public class Main { missing }")
        );
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        ExecutionWorkerMain.run(new ByteArrayInputStream(request), output);

        WorkerExecutionResponse response = objectMapper.readValue(
                output.toByteArray(),
                WorkerExecutionResponse.class
        );
        assertEquals(ExecutionStatus.COMPILATION_ERROR, response.status());
        assertTrue(new String(output.toByteArray(), StandardCharsets.UTF_8)
                .contains("COMPILATION_ERROR"));
    }
}
