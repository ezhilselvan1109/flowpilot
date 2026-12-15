package dev.flowpilot.server.http;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.server.FlowpilotServer;
import dev.flowpilot.server.config.ServerConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Integration tests verifying {@link FlowpilotServer} security controls, origin/CSRF enforcement,
 * request validation, secret redaction, project/task/workflow/agent queries, and atomic settings
 * updates over live loopback HTTP (DOC-207).
 */
public class FlowpilotServerSecurityAndRestTest {

    private static final Instant T0 = Instant.parse("2026-12-15T03:05:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CONTROL_TOKEN = "ctrl-token-9876543210abcdef";
    private static final String READ_TOKEN = "read-token-1234567890abcdef";

    @Test
    void enforcesBearerAuthScopeOriginSizeValidationAndRestQueries(@TempDir Path tempDir) throws Exception {
        Path ws = initSampleWorkspace(tempDir.resolve("alpha-ws"), "alpha");
        ServerConfig config = new ServerConfig(
                "127.0.0.1",
                0,
                CONTROL_TOKEN,
                Optional.of(READ_TOKEN),
                false,
                Set.of("http://127.0.0.1:5173", "http://localhost:5173"),
                4096,
                64,
                Duration.ofSeconds(15),
                List.of(new ServerConfig.ProjectRegistration("alpha", ws)));

        try (FlowpilotServer server = FlowpilotServer.create(
                config, new ProjectManager(), List.of(), new SecretRedactor(), Clock.fixed(T0, ZoneOffset.UTC))
                .start(new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))) {

            HttpClient http = HttpClient.newHttpClient();
            String base = server.baseUrl();

            // 1. Authentication & URL credential leakage guards
            HttpResponse<String> noAuth = get(http, base + "/projects", null, null);
            assertThat(noAuth.statusCode()).isEqualTo(401);
            assertThat(JSON.readTree(noAuth.body()).path("errorCode").asText()).isEqualTo("UNAUTHORIZED");

            HttpResponse<String> badAuth = get(http, base + "/projects", "wrong-token", null);
            assertThat(badAuth.statusCode()).isEqualTo(401);

            HttpResponse<String> queryLeak = get(http, base + "/projects?token=" + CONTROL_TOKEN, CONTROL_TOKEN, null);
            assertThat(queryLeak.statusCode()).isEqualTo(401);

            // 2. Read-only token allowed for GET, forbidden for mutating PUT/POST
            HttpResponse<String> readOk = get(http, base + "/projects", READ_TOKEN, null);
            assertThat(readOk.statusCode()).isEqualTo(200);
            JsonNode projects = JSON.readTree(readOk.body());
            assertThat(projects).hasSize(1);
            assertThat(projects.get(0).path("projectId").asText()).isEqualTo("alpha");
            assertThat(projects.get(0).path("totalTasks").asInt()).isEqualTo(2);
            assertThat(readOk.body()).doesNotContain(ws.toAbsolutePath().toString());
            assertThat(readOk.body()).doesNotContain(CONTROL_TOKEN);

            HttpResponse<String> readForbiddenPut = putJson(
                    http, base + "/projects/alpha/settings", READ_TOKEN, "http://127.0.0.1:5173",
                    "{\"maxRetries\":1}");
            assertThat(readForbiddenPut.statusCode()).isEqualTo(403);
            assertThat(JSON.readTree(readForbiddenPut.body()).path("errorCode").asText()).isEqualTo("FORBIDDEN");

            // 3. Untrusted Origin & CORS preflight rejected
            HttpResponse<String> badOriginPut = putJson(
                    http, base + "/projects/alpha/settings", CONTROL_TOKEN, "https://evil.example.com",
                    "{\"maxRetries\":1}");
            assertThat(badOriginPut.statusCode()).isEqualTo(403);

            HttpResponse<String> badPreflight = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/projects"))
                            .header("Origin", "https://evil.example.com")
                            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(badPreflight.statusCode()).isEqualTo(403);

            // 4. Malformed JSON, unknown fields, missing Content-Type, oversized payload
            HttpResponse<String> badJson = putJson(
                    http, base + "/projects/alpha/settings", CONTROL_TOKEN, null, "{bad-json");
            assertThat(badJson.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(badJson.body()).path("errorCode").asText()).isEqualTo("INVALID_JSON");

            HttpResponse<String> unknownField = putJson(
                    http, base + "/projects/alpha/settings", CONTROL_TOKEN, null,
                    "{\"arbitraryPath\":\"/etc/passwd\"}");
            assertThat(unknownField.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(unknownField.body()).path("errorCode").asText()).isEqualTo("INVALID_JSON");

            HttpResponse<String> wrongCt = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/projects/alpha/settings"))
                            .header("Authorization", "Bearer " + CONTROL_TOKEN)
                            .header("Content-Type", "text/plain")
                            .PUT(HttpRequest.BodyPublishers.ofString("{}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(wrongCt.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(wrongCt.body()).path("errorCode").asText()).isEqualTo("INVALID_CONTENT_TYPE");

            for (String jsonPostPath : List.of(
                    "/executions",
                    "/executions/run-1/resume",
                    "/approvals/appr-1/approve",
                    "/approvals/appr-1/reject")) {
                HttpResponse<String> missingCtPost = postEmpty(
                        http, base + jsonPostPath, CONTROL_TOKEN, "http://127.0.0.1:5173");
                assertThat(missingCtPost.statusCode())
                        .as("POST %s without Content-Type", jsonPostPath)
                        .isEqualTo(400);
                assertThat(JSON.readTree(missingCtPost.body()).path("errorCode").asText())
                        .isEqualTo("INVALID_CONTENT_TYPE");
            }

            // Empty-body lifecycle endpoints remain exempt from Content-Type: application/json
            HttpResponse<String> pauseNoCt = postEmpty(
                    http, base + "/executions/missing-run/pause", CONTROL_TOKEN, "http://127.0.0.1:5173");
            assertThat(pauseNoCt.statusCode()).isEqualTo(404);
            assertThat(JSON.readTree(pauseNoCt.body()).path("errorCode").asText()).isEqualTo("NOT_FOUND");

            HttpResponse<String> cancelNoCt = postEmpty(
                    http, base + "/executions/missing-run/cancel", CONTROL_TOKEN, "http://127.0.0.1:5173");
            assertThat(cancelNoCt.statusCode()).isEqualTo(404);
            assertThat(JSON.readTree(cancelNoCt.body()).path("errorCode").asText()).isEqualTo("NOT_FOUND");

            String oversized = "{\"preferredAdapter\":\"" + "x".repeat(5000) + "\"}";
            HttpResponse<String> tooLarge = putJson(
                    http, base + "/projects/alpha/settings", CONTROL_TOKEN, null, oversized);
            assertThat(tooLarge.statusCode()).isEqualTo(413);

            // 5. Valid atomic settings update & audit persistence
            HttpResponse<String> updatedSettings = putJson(
                    http, base + "/projects/alpha/settings", CONTROL_TOKEN, "http://127.0.0.1:5173",
                    """
                    {
                      "executionMode": "AUTOMATIC",
                      "preferredAdapter": "mock",
                      "maxPromptTokens": 12000,
                      "taskTimeoutSeconds": 300,
                      "maxRetries": 1,
                      "sandboxEnabled": true
                    }
                    """);
            assertThat(updatedSettings.statusCode()).isEqualTo(200);
            JsonNode detail = JSON.readTree(updatedSettings.body());
            assertThat(detail.path("summary").path("executionMode").asText()).isEqualTo("AUTOMATIC");
            assertThat(detail.path("summary").path("preferredAdapter").asText()).isEqualTo("mock");
            assertThat(detail.path("maxPromptTokens").asInt()).isEqualTo(12000);
            assertThat(detail.path("paths").path("tasksDir").asText()).isEqualTo("tasks");

            // Invalid traversal path update leaves settings untouched
            HttpResponse<String> escapingSettings = putJson(
                    http, base + "/projects/alpha/settings", CONTROL_TOKEN, null,
                    "{\"defaultWorkflow\":\"../outside.yaml\"}");
            assertThat(escapingSettings.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(get(http, base + "/projects/alpha", READ_TOKEN, null).body())
                    .path("summary").path("defaultWorkflow").asText()).isEqualTo("workflows/hybrid.yaml");

            // 6. Tasks, TaskDetail, Workflows, Agents, 404/400 checks, and SecretRedactor check
            HttpResponse<String> tasksResp = get(http, base + "/tasks?projectId=alpha&executionMode=MANUAL", READ_TOKEN, null);
            assertThat(tasksResp.statusCode()).isEqualTo(200);
            JsonNode tasksJson = JSON.readTree(tasksResp.body());
            assertThat(tasksJson).hasSize(1);
            assertThat(tasksJson.get(0).path("taskId").asText()).isEqualTo("TASK-002");
            assertThat(tasksJson.get(0).path("eligible").asBoolean()).isFalse();

            HttpResponse<String> task1Resp = get(http, base + "/tasks/TASK-001?projectId=alpha", READ_TOKEN, null);
            assertThat(task1Resp.statusCode()).isEqualTo(200);
            JsonNode task1 = JSON.readTree(task1Resp.body());
            assertThat(task1.path("summary").path("eligible").asBoolean()).isTrue();
            assertThat(task1.path("objective").asText()).contains(SecretRedactor.REDACTION_MARKER)
                    .doesNotContain("sk-taskSecretToken987654");

            HttpResponse<String> workflowsResp = get(http, base + "/workflows?projectId=alpha", READ_TOKEN, null);
            assertThat(workflowsResp.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(workflowsResp.body()).path("workflows")).isNotEmpty();

            HttpResponse<String> agentsResp = get(http, base + "/agents?projectId=alpha", READ_TOKEN, null);
            assertThat(agentsResp.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(agentsResp.body()))
                    .anySatisfy(node -> assertThat(node.path("adapterId").asText()).isEqualTo("mock"));

            assertThat(get(http, base + "/projects/unknown-proj", READ_TOKEN, null).statusCode()).isEqualTo(404);
            assertThat(get(http, base + "/projects/%2E%2E", READ_TOKEN, null).statusCode()).isEqualTo(400);
            assertThat(get(http, base + "/tasks/BAD-ID?projectId=alpha", READ_TOKEN, null).statusCode()).isEqualTo(400);
            assertThat(get(http, base + "/tasks/TASK-999?projectId=alpha", READ_TOKEN, null).statusCode()).isEqualTo(404);
        }
    }

    @Test
    void generatesRandomTokenOnceOnStartupWithoutExposingThroughApi(@TempDir Path tempDir) throws Exception {
        Path ws = initSampleWorkspace(tempDir.resolve("auto-tok-ws"), "alpha");
        ServerConfig config = ServerConfig.forProjects(
                "127.0.0.1",
                0,
                null,
                Optional.empty(),
                List.of(new ServerConfig.ProjectRegistration("alpha", ws)),
                Duration.ofSeconds(15));

        ByteArrayOutputStream stdoutCapture = new ByteArrayOutputStream();
        try (FlowpilotServer server = FlowpilotServer.create(
                config, new ProjectManager(), List.of(), new SecretRedactor(), Clock.fixed(T0, ZoneOffset.UTC))
                .start(new PrintStream(stdoutCapture, true, StandardCharsets.UTF_8))) {

            String banner = stdoutCapture.toString(StandardCharsets.UTF_8);
            assertThat(banner).contains("Generated local bearer token").contains(config.bearerToken());

            HttpClient http = HttpClient.newHttpClient();
            HttpResponse<String> ok = get(http, server.baseUrl() + "/projects", config.bearerToken(), null);
            assertThat(ok.statusCode()).isEqualTo(200);
            assertThat(ok.body()).doesNotContain(config.bearerToken());
        }
    }

    public static Path initSampleWorkspace(Path ws, String projectId) throws IOException {
        ProjectManager pm = new ProjectManager();
        pm.initProject(ws, new ProjectManager.ProjectInitOptions(projectId, "Sample " + projectId, ExecutionMode.HYBRID, false));

        Files.createDirectories(ws.resolve(".flowpilot/rules"));
        Files.writeString(ws.resolve(".flowpilot/rules/coding-standards.md"), "# Coding Standards\nKeep tests deterministic.\n", StandardCharsets.UTF_8);
        Files.writeString(ws.resolve(".flowpilot/rules/verification-rules.md"), "# Verification Rules\nVerify generated outputs.\n", StandardCharsets.UTF_8);
        Files.writeString(ws.resolve(".flowpilot/rules/security-policy.md"), "# Security Policy\nNever log secrets.\n", StandardCharsets.UTF_8);

        Files.createDirectories(ws.resolve(".flowpilot/templates"));
        Path repoTemplate = Path.of(".flowpilot/templates/prompt-template.md").toAbsolutePath().normalize();
        if (!Files.exists(repoTemplate)) {
            repoTemplate = Path.of("../.flowpilot/templates/prompt-template.md").toAbsolutePath().normalize();
        }
        Files.copy(repoTemplate, ws.resolve(".flowpilot/templates/prompt-template.md"));

        Files.createDirectories(ws.resolve("workflows"));
        Path repoWorkflow = Path.of("workflows/hybrid.yaml").toAbsolutePath().normalize();
        if (!Files.exists(repoWorkflow)) {
            repoWorkflow = Path.of("../workflows/hybrid.yaml").toAbsolutePath().normalize();
        }
        Files.copy(repoWorkflow, ws.resolve("workflows/hybrid.yaml"));

        Files.createDirectories(ws.resolve("tasks/phase-01"));
        Files.writeString(ws.resolve("tasks/phase-01/TASK-001.md"), """
                ---
                id: TASK-001
                title: Bootstrap Core Artifact
                phase: PHASE-01
                priority: HIGH
                status: PENDING
                dependencies: []
                execution_mode: AUTOMATIC
                max_retries: 1
                timeout_seconds: 60
                ---

                # Objective
                Generate deliverable safely without leaking sk-taskSecretToken987654.

                # Expected Files
                - `out-1.txt`

                # Acceptance Criteria
                - Output file created cleanly

                # Verification Commands
                - `java -version`
                """, StandardCharsets.UTF_8);

        Files.writeString(ws.resolve("tasks/phase-01/TASK-002.md"), """
                ---
                id: TASK-002
                title: Manual Gate Review
                phase: PHASE-01
                priority: CRITICAL
                status: PENDING
                dependencies:
                  - TASK-001
                execution_mode: MANUAL
                max_retries: 1
                timeout_seconds: 60
                ---

                # Objective
                Wait for explicit operator approval before proceeding.

                # Expected Files
                - `out-2.txt`

                # Acceptance Criteria
                - Manual approval recorded

                # Verification Commands
                - `java -version`
                """, StandardCharsets.UTF_8);
        return ws;
    }

    public static HttpResponse<String> get(HttpClient client, String url, String token, String origin)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).GET();
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            builder.header("Origin", origin);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    public static HttpResponse<String> putJson(HttpClient client, String url, String token, String origin, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            builder.header("Origin", origin);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    public static HttpResponse<String> postJson(HttpClient client, String url, String token, String origin, String body)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            builder.header("Origin", origin);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    public static HttpResponse<String> postEmpty(HttpClient client, String url, String token, String origin)
            throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .POST(HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (origin != null) {
            builder.header("Origin", origin);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
