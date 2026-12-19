package com.tracelab.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tracelab.TestExecutionWorkerConfiguration;
import com.tracelab.execution.ExecutionRepository;
import com.tracelab.project.ProjectRepository;
import com.tracelab.trace.TraceEventRepository;
import com.tracelab.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestExecutionWorkerConfiguration.class)
class ExecutionControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ExecutionRepository executionRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TraceEventRepository traceEventRepository;

    @BeforeEach
    void clearData() {
        traceEventRepository.deleteAll();
        executionRepository.deleteAll();
        projectRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void executesJavaSourceAndSavesHistory() throws Exception {
        String token = registerAndGetToken("runner@example.com");

        MvcResult result = mockMvc.perform(post("/api/executions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceCode":"public class Main {\\n  public static void main(String[] args) {\\n    int total = 15;\\n    System.out.println(\\\"TraceLab output \\\" + total);\\n  }\\n}"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.stdout").value(containsString("TraceLab output")))
                .andExpect(jsonPath("$.exitCode").value(0))
                .andReturn();

        long executionId = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id").longValue();

        mockMvc.perform(get("/api/executions")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(executionId));

        mockMvc.perform(get("/api/executions/" + executionId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"));

        mockMvc.perform(get("/api/executions/" + executionId + "/source")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(executionId))
                .andExpect(jsonPath("$.sourceCode").value(containsString("TraceLab output")));

        mockMvc.perform(get("/api/executions/" + executionId + "/trace-events")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$[*].eventType")
                        .value(org.hamcrest.Matchers.hasItem("PROGRAM_START")))
                .andExpect(jsonPath("$[*].eventType")
                        .value(org.hamcrest.Matchers.hasItem("LINE_EXECUTED")))
                .andExpect(jsonPath("$[?(@.eventType=='LINE_EXECUTED')].variablesJson")
                        .value(org.hamcrest.Matchers.hasItem(
                                containsString("\"total\":\"15\"")
                        )))
                .andExpect(jsonPath("$[?(@.eventType=='LINE_EXECUTED')].callStackJson")
                        .value(org.hamcrest.Matchers.hasItem(
                                containsString("main@4")
                        )));
    }

    @Test
    void capturesCompilerErrorsAndRuntimeErrors() throws Exception {
        String token = registerAndGetToken("runner@example.com");

        mockMvc.perform(post("/api/executions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceCode":"public class Main { public static void main(String[] args) { missing; } }"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPILATION_ERROR"))
                .andExpect(jsonPath("$.stderr").isNotEmpty());

        mockMvc.perform(post("/api/executions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceCode":"public class Main { public static void main(String[] args) { throw new RuntimeException(\\\"boom\\\"); } }"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RUNTIME_ERROR"))
                .andExpect(jsonPath("$.stderr").isNotEmpty());
    }

    @Test
    void preventsAccessToAnotherUsersExecution() throws Exception {
        String ownerToken = registerAndGetToken("owner@example.com");
        String otherToken = registerAndGetToken("other@example.com");

        MvcResult result = mockMvc.perform(post("/api/executions")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceCode":"public class Main { public static void main(String[] args) { } }"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();

        long executionId = objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id").longValue();

        mockMvc.perform(get("/api/executions/" + executionId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/executions/" + executionId + "/source")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    private String registerAndGetToken(String email) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"correct-horse"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("accessToken").asText();
    }
}
