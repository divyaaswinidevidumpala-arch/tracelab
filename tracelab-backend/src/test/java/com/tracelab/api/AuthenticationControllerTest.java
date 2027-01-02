package com.tracelab.api;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.isEmptyString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;

import javax.crypto.SecretKey;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.tracelab.TestExecutionWorkerConfiguration;
import com.tracelab.user.UserRepository;
import com.tracelab.execution.ExecutionRepository;
import com.tracelab.trace.TraceEventRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestExecutionWorkerConfiguration.class)
class AuthenticationControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ExecutionRepository executionRepository;

    @Autowired
    private TraceEventRepository traceEventRepository;

    @Autowired
    private JsonMapper objectMapper;

    @Autowired
    private SecretKey signingKey;

    @BeforeEach
    void clearUsers() {
        traceEventRepository.deleteAll();
        executionRepository.deleteAll();
        userRepository.deleteAll();
    }

    @Test
    void registersAndLogsInWithIssuedJwt() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"Learner@Example.com","password":"correct-horse"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").value(not(isEmptyString())))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.user.email").value("learner@example.com"));

        var savedUser = userRepository.findByEmailIgnoreCase("learner@example.com").orElseThrow();
        org.junit.jupiter.api.Assertions.assertTrue(passwordEncoder.matches(
                "correct-horse",
                savedUser.getPasswordHash()
        ));

        MvcResult loginResult = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"LEARNER@example.com","password":"correct-horse"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value(not(isEmptyString())))
                .andReturn();

        JsonNode loginResponse = objectMapper.readTree(loginResult.getResponse().getContentAsString());
        String token = loginResponse.get("accessToken").asText();
        JsonNode tokenHeader = objectMapper.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[0]));
        org.junit.jupiter.api.Assertions.assertEquals("HS384", tokenHeader.path("alg").asText());
        mockMvc.perform(get("/api/private-check").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsDuplicateRegistrationAndInvalidCredentials() throws Exception {
        String registerRequest = """
                {"email":"learner@example.com","password":"correct-horse"}
                """;
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerRequest))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(registerRequest))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("An account with this email already exists"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"learner@example.com","password":"incorrect-password"}
                                """))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsCompressedEncryptedJwtWithoutAuthenticating() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        var recipientKeyPair = keyPairGenerator.generateKeyPair();

        String encryptedToken = Jwts.builder()
                .subject("attacker@example.com")
                .compressWith(Jwts.ZIP.DEF)
                .encryptWith(
                        recipientKeyPair.getPublic(),
                        Jwts.KEY.RSA_OAEP_256,
                        Jwts.ENC.A256GCM
                )
                .compact();

        mockMvc.perform(get("/api/private-check")
                        .header("Authorization", "Bearer " + encryptedToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsMalformedJwtWithoutAuthenticating() throws Exception {
        mockMvc.perform(get("/api/private-check")
                        .header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsExpiredJwtWithoutAuthenticating() throws Exception {
        String expiredToken = signedToken(
                signingKey,
                Instant.now().minusSeconds(60)
        );

        mockMvc.perform(get("/api/private-check")
                        .header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsJwtWithInvalidSignatureWithoutAuthenticating() throws Exception {
        byte[] otherSigningKeyBytes = signingKey.getEncoded();
        otherSigningKeyBytes[0] ^= 1;
        SecretKey otherSigningKey = Keys.hmacShaKeyFor(otherSigningKeyBytes);
        String token = signedToken(otherSigningKey, Instant.now().plusSeconds(300));

        mockMvc.perform(get("/api/private-check")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void keepsProtectedRoutesPrivateAndAuthSubtreePublic() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/auth/unknown"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/health/"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/authentic"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/projects"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void handlesCorsPreflightForAllowedAndDisallowedOrigins() throws Exception {
        mockMvc.perform(options("/api/projects")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "DELETE")
                        .header("Access-Control-Request-Headers", "Authorization,Content-Type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Methods",
                        org.hamcrest.Matchers.containsString("DELETE")))
                .andExpect(header().string("Access-Control-Allow-Headers",
                        org.hamcrest.Matchers.containsString("Authorization")));

        mockMvc.perform(options("/api/projects")
                        .header("Origin", "https://untrusted.example")
                        .header("Access-Control-Request-Method", "DELETE"))
                .andExpect(status().isForbidden());
    }

    @Test
    void validatesRegistrationInput() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"not-an-email","password":"short"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").exists());
    }

    private String signedToken(SecretKey key, Instant expiresAt) {
        Instant issuedAt = expiresAt.minusSeconds(60);
        return Jwts.builder()
                .subject("learner@example.com")
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .signWith(key)
                .compact();
    }
}
