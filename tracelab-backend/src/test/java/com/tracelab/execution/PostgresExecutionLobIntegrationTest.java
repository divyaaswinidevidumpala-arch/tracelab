package com.tracelab.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;

import com.tracelab.project.Project;
import com.tracelab.project.ProjectRepository;
import com.tracelab.trace.TraceEventService;
import com.tracelab.trace.TraceEventType;
import com.tracelab.user.User;
import com.tracelab.user.UserRepository;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Testcontainers(disabledWithoutDocker = true)
@EnabledIfSystemProperty(
        named = "tracelab.postgres.integration-tests",
        matches = "true"
)
class PostgresExecutionLobIntegrationTest {
    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private ExecutionRepository executionRepository;

    @Autowired
    private TraceEventService traceEventService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void configurePostgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", POSTGRES::getDriverClassName);
        registry.add("spring.flyway.enabled", () -> true);
        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }

    @Test
    void createsFreshSchemaAndPersistsAuthenticationProjectsExecutionsAndTraceEvents() throws Exception {
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND type = 'SQL'",
                Integer.class
        ));
        String email = "fresh-" + UUID.randomUUID() + "@example.test";
        String token = registerAndLogin(email);
        MvcResult projectResult = mockMvc.perform(post("/api/projects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"PostgreSQL project","description":"Migration verification"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("PostgreSQL project"))
                .andReturn();
        long projectId = jsonLong(projectResult, "id");

        mockMvc.perform(put("/api/projects/" + projectId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Updated PostgreSQL project","description":"Updated"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Updated PostgreSQL project"));
        mockMvc.perform(get("/api/projects")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(projectId));
        MvcResult disposableProjectResult = mockMvc.perform(post("/api/projects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Delete verification","description":""}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        long disposableProjectId = jsonLong(disposableProjectResult, "id");
        mockMvc.perform(delete("/api/projects/" + disposableProjectId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        User owner = userRepository.findByEmailIgnoreCase(email).orElseThrow();
        Project project = projectRepository.findById(projectId).orElseThrow();
        String sourceCode = "public class Main { // " + "\u03bb".repeat(8192) + "\n}";
        String stdout = "ready \uD83C\uDF31\n" + "output".repeat(1024);
        String stderr = "diagnostic \u03a9\n" + "error".repeat(1024);
        Execution execution = executionRepository.saveAndFlush(
                new Execution(sourceCode, ExecutionStatus.SUCCESS, owner, project)
        );
        execution.complete(ExecutionStatus.SUCCESS, stdout, stderr, 0);
        executionRepository.saveAndFlush(execution);
        traceEventService.addEvent(
                execution.getId(),
                0,
                1,
                "main",
                TraceEventType.PROGRAM_START,
                email
        );

        assertEquals(3L, ((Number) entityManager.createNativeQuery("""
                SELECT COUNT(*)
                FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND table_name = 'executions'
                  AND column_name IN ('source_code', 'stdout', 'stderr')
                  AND udt_name = 'oid'
                """).getSingleResult()).longValue());

        entityManager.clear();
        Execution reloaded = executionRepository.findById(execution.getId()).orElseThrow();
        assertEquals(sourceCode, reloaded.getSourceCode());
        assertEquals(stdout, reloaded.getStdout());
        assertEquals(stderr, reloaded.getStderr());
        assertEquals(0, reloaded.getExitCode());

        mockMvc.perform(get("/api/executions")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(execution.getId()));
        mockMvc.perform(get("/api/executions/" + execution.getId() + "/source")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceCode").value(sourceCode));
        mockMvc.perform(get("/api/executions/" + execution.getId() + "/trace-events")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].sequence").value(0))
                .andExpect(jsonPath("$[0].eventType").value("PROGRAM_START"));
    }

    @Test
    void controlledBaselineAdoptsMatchingSchemaWithoutApplyingV1OrChangingRows() throws Exception {
        String schema = "adoption_" + UUID.randomUUID().toString().replace("-", "");
        String separator = POSTGRES.getJdbcUrl().contains("?") ? "&" : "?";
        String jdbcUrl = POSTGRES.getJdbcUrl() + separator + "currentSchema=" + schema;

        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        ); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }

        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                jdbcUrl,
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );
        new ResourceDatabasePopulator(
                new ClassPathResource("db/fixture/pre_flyway_schema.sql")
        ).execute(dataSource);
        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement();
                ResultSet columns = statement.executeQuery("""
                        SELECT COUNT(*) AS column_count,
                               COUNT(*) FILTER (WHERE udt_name = 'oid') AS oid_count
                        FROM information_schema.columns
                        WHERE table_schema = current_schema()
                          AND table_name IN ('users', 'projects', 'executions', 'trace_events')
                        """)) {
            assertTrue(columns.next());
            assertEquals(29, columns.getInt("column_count"));
            assertEquals(3, columns.getInt("oid_count"));
        }

        Flyway flyway = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .schemas(schema)
                .defaultSchema(schema)
                .baselineVersion("1")
                .baselineOnMigrate(false)
                .load();
        flyway.baseline();
        flyway.migrate();

        try (Connection connection = dataSource.getConnection();
                Statement statement = connection.createStatement()) {
            try (ResultSet history = statement.executeQuery("""
                    SELECT version, type
                    FROM flyway_schema_history
                    WHERE success = TRUE
                    """)) {
                assertTrue(history.next());
                assertEquals("1", history.getString("version"));
                assertEquals("BASELINE", history.getString("type"));
                assertTrue(!history.next(), "V1 must not be replayed over the adopted schema");
            }

            try (ResultSet records = statement.executeQuery("""
                    SELECT users.email,
                           projects.name,
                           lo_get(executions.source_code) AS source_code,
                           lo_get(executions.stdout) AS stdout,
                           trace_events.sequence_number
                    FROM users
                    JOIN projects ON projects.owner_id = users.id
                    JOIN executions ON executions.owner_id = users.id
                    JOIN trace_events ON trace_events.execution_id = executions.id
                    WHERE users.email = 'baseline@example.test'
                    """)) {
                assertTrue(records.next());
                assertEquals("baseline@example.test", records.getString("email"));
                assertEquals("Baseline project", records.getString("name"));
                assertEquals(
                        "public class Main {}",
                        new String(records.getBytes("source_code"), StandardCharsets.UTF_8)
                );
                assertEquals(
                        "baseline stdout",
                        new String(records.getBytes("stdout"), StandardCharsets.UTF_8)
                );
                assertEquals(0, records.getInt("sequence_number"));
                assertTrue(!records.next());
            }
        }
    }

    @Test
    @Transactional
    void preservesEmptyPostgresLargeObjectOutput() {
        User owner = createOwner();
        Execution execution = executionRepository.saveAndFlush(
                new Execution("public class Main {}", ExecutionStatus.SUCCESS, owner, null)
        );
        Long executionId = execution.getId();

        entityManager.clear();
        Execution reloaded = entityManager.find(Execution.class, executionId);

        assertEquals("", reloaded.getStdout());
        assertEquals("", reloaded.getStderr());
        assertNotNull(reloaded.getStartedAt());
    }

    private String registerAndLogin(String email) throws Exception {
        MvcResult registerResult = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"correct-horse"}
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn();

        String token = jsonString(registerResult, "accessToken");
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"correct-horse"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
        return token;
    }

    private User createOwner() {
        return userRepository.saveAndFlush(new User(
                "lob-" + UUID.randomUUID() + "@example.test",
                "unused-password-hash"
        ));
    }

    private long jsonLong(MvcResult result, String property) throws Exception {
        return Long.parseLong(jsonString(result, property));
    }

    private String jsonString(MvcResult result, String property) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get(property).asText();
    }
}
