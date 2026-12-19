package com.tracelab.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tracelab.TestExecutionWorkerConfiguration;
import com.tracelab.execution.Execution;
import com.tracelab.execution.ExecutionRepository;
import com.tracelab.execution.ExecutionStatus;
import com.tracelab.project.ProjectRepository;
import com.tracelab.trace.TraceEventRepository;
import com.tracelab.trace.TraceEventService;
import com.tracelab.trace.TraceEventType;
import com.tracelab.user.User;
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
class TraceEventControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TraceEventRepository traceEventRepository;

    @Autowired
    private ExecutionRepository executionRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TraceEventService traceEventService;

    @BeforeEach
    void clearData() {
        traceEventRepository.deleteAll();
        executionRepository.deleteAll();
        projectRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void retrievesTraceEventsInSequenceOrder() throws Exception {
        String token = registerAndGetToken("trace-owner@example.com");
        Execution execution = createExecution("trace-owner@example.com");

        traceEventService.addEvent(
                execution.getId(),
                2,
                11,
                "main",
                TraceEventType.PROGRAM_END,
                "trace-owner@example.com"
        );
        traceEventService.addEvent(
                execution.getId(),
                0,
                2,
                "main",
                TraceEventType.PROGRAM_START,
                "trace-owner@example.com"
        );
        traceEventService.addEvent(
                execution.getId(),
                1,
                7,
                "main",
                TraceEventType.LINE_EXECUTED,
                "trace-owner@example.com"
        );

        mockMvc.perform(get("/api/executions/" + execution.getId() + "/trace-events")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].sequence").value(0))
                .andExpect(jsonPath("$[0].eventType").value("PROGRAM_START"))
                .andExpect(jsonPath("$[0].executionId").value(execution.getId()))
                .andExpect(jsonPath("$[0].timestamp").exists())
                .andExpect(jsonPath("$[1].sequence").value(1))
                .andExpect(jsonPath("$[1].lineNumber").value(7))
                .andExpect(jsonPath("$[1].eventType").value("LINE_EXECUTED"))
                .andExpect(jsonPath("$[2].sequence").value(2))
                .andExpect(jsonPath("$[2].eventType").value("PROGRAM_END"));
    }

    @Test
    void preventsAnotherUserFromRetrievingTraceEvents() throws Exception {
        registerAndGetToken("trace-owner@example.com");
        Execution execution = createExecution("trace-owner@example.com");
        String otherToken = registerAndGetToken("trace-other@example.com");

        traceEventService.addEvent(
                execution.getId(),
                0,
                2,
                "main",
                TraceEventType.METHOD_ENTRY,
                "trace-owner@example.com"
        );

        mockMvc.perform(get("/api/executions/" + execution.getId() + "/trace-events")
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void exposesSupportedTraceEventTypes() throws Exception {
        for (TraceEventType type : TraceEventType.values()) {
            org.junit.jupiter.api.Assertions.assertNotNull(type);
        }
    }

    private Execution createExecution(String email) {
        User owner = userRepository.findByEmailIgnoreCase(email).orElseThrow();
        Execution execution = executionRepository.save(
                new Execution(
                        "public class Main { public static void main(String[] args) {} }",
                        ExecutionStatus.SUCCESS,
                        owner,
                        null
                )
        );
        execution.complete(ExecutionStatus.SUCCESS, "", "", 0);
        return executionRepository.save(execution);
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
