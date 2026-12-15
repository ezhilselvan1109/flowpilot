package dev.flowpilot.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.flowpilot.adapters.mock.MockAgentAdapter;
import dev.flowpilot.adapters.mock.MockAgentAdapter.ScriptedBehavior;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.server.config.ServerConfig;
import dev.flowpilot.server.http.FlowpilotServerSecurityAndRestTest;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Live API contract verification against {@code docs/09-release/dashboard-openapi-contract.yaml}
 * exercising all 18 endpoint operations, schema parity ({@code required} + {@code additionalProperties: false}),
 * query parameter bounds, {@code 405} method handling, and CLI entrypoint parsing.
 */
class OpenApiContractComplianceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());
    private static final String CONTROL_TOKEN = "contract-ctrl-token-1234567890";
    private static final String READ_TOKEN = "contract-read-token-1234567890";
    private static final String ORIGIN = "http://127.0.0.1:5173";

    @Test
    void exercisesAll18OpenApiEndpointsAndValidatesSchemaAndBounds(@TempDir Path tempDir) throws Exception {
        Path openApiPath = locateOpenApiSpec();
        JsonNode spec = YAML.readTree(Files.readString(openApiPath, StandardCharsets.UTF_8));
        JsonNode pathsNode = spec.path("paths");
        JsonNode schemas = spec.path("components").path("schemas");

        Map<String, Integer> tagCounts = new HashMap<>();
        int totalOperations = 0;
        for (Iterator<Map.Entry<String, JsonNode>> pathIt = pathsNode.fields(); pathIt.hasNext(); ) {
            Map.Entry<String, JsonNode> pathEntry = pathIt.next();
            for (Iterator<Map.Entry<String, JsonNode>> methodIt = pathEntry.getValue().fields(); methodIt.hasNext(); ) {
                Map.Entry<String, JsonNode> opEntry = methodIt.next();
                totalOperations++;
                String tag = opEntry.getValue().path("tags").get(0).asText();
                tagCounts.merge(tag, 1, Integer::sum);
            }
        }
        assertThat(pathsNode.size()).isEqualTo(18);
        assertThat(totalOperations).isEqualTo(19);
        assertThat(tagCounts)
                .containsEntry("Projects", 3)
                .containsEntry("Tasks", 2)
                .containsEntry("Workflows", 1)
                .containsEntry("Executions", 8)
                .containsEntry("Approvals", 3)
                .containsEntry("Agents", 1)
                .containsEntry("Events", 1);

        Path ws = FlowpilotServerSecurityAndRestTest.initSampleWorkspace(tempDir.resolve("contract-ws"), "alpha");
        MockAgentAdapter mock = new MockAgentAdapter();
        mock.scriptTask(
                new TaskId("TASK-001"),
                ScriptedBehavior.generateFiles("Step 1 completed", Map.of("out-1.txt", "ok-1")));
        mock.scriptTask(
                new TaskId("TASK-002"),
                ScriptedBehavior.generateFiles("Step 2 completed", Map.of("out-2.txt", "ok-2")));

        ServerConfig config = new ServerConfig(
                "127.0.0.1",
                0,
                CONTROL_TOKEN,
                Optional.of(READ_TOKEN),
                false,
                Set.of(ORIGIN),
                65536,
                64,
                Duration.ofSeconds(10),
                List.of(new ServerConfig.ProjectRegistration("alpha", ws)));

        try (FlowpilotServer server = FlowpilotServer.create(
                config, new ProjectManager(), List.of(mock), new SecretRedactor(), Clock.systemUTC())
                .start(new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8))) {

            HttpClient http = HttpClient.newHttpClient();
            String base = server.baseUrl();
            Set<String> coveredOperations = new HashSet<>();

            // 1. GET /projects
            HttpResponse<String> r1 = FlowpilotServerSecurityAndRestTest.get(http, base + "/projects", READ_TOKEN, null);
            assertThat(r1.statusCode()).isEqualTo(200);
            assertArrayMatchesSchema(JSON.readTree(r1.body()), "ProjectSummary", schemas);
            coveredOperations.add("GET /projects");

            // 2. GET /projects/{projectId}
            HttpResponse<String> r2 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/projects/alpha", READ_TOKEN, null);
            assertThat(r2.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r2.body()), "ProjectDetail", schemas);
            coveredOperations.add("GET /projects/{projectId}");

            // 3. PUT /projects/{projectId}/settings
            HttpResponse<String> r3 = FlowpilotServerSecurityAndRestTest.putJson(
                    http, base + "/projects/alpha/settings", CONTROL_TOKEN, ORIGIN, "{\"maxRetries\":2}");
            assertThat(r3.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r3.body()), "ProjectDetail", schemas);
            coveredOperations.add("PUT /projects/{projectId}/settings");

            // 4. GET /tasks (+ OpenAPI search maxLength=200 guard)
            HttpResponse<String> r4 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/tasks?projectId=alpha", READ_TOKEN, null);
            assertThat(r4.statusCode()).isEqualTo(200);
            assertArrayMatchesSchema(JSON.readTree(r4.body()), "TaskSummary", schemas);
            coveredOperations.add("GET /tasks");
            assertThat(FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/tasks?projectId=alpha&search=" + "a".repeat(201), READ_TOKEN, null).statusCode())
                    .isEqualTo(400);

            // 5. GET /tasks/{taskId}
            HttpResponse<String> r5 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/tasks/TASK-001?projectId=alpha", READ_TOKEN, null);
            assertThat(r5.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r5.body()), "TaskDetail", schemas);
            coveredOperations.add("GET /tasks/{taskId}");

            // 6. GET /workflows
            HttpResponse<String> r6 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/workflows?projectId=alpha", READ_TOKEN, null);
            assertThat(r6.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r6.body()), "WorkflowCatalog", schemas);
            coveredOperations.add("GET /workflows");

            // 7. POST /executions (HYBRID mode -> completes TASK-001, pauses at TASK-002)
            HttpResponse<String> r7 = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions",
                    CONTROL_TOKEN,
                    ORIGIN,
                    "{\"projectId\":\"alpha\",\"workflowPath\":\"workflows/hybrid.yaml\","
                            + "\"executionMode\":\"HYBRID\",\"adapterId\":\"mock\",\"ownerId\":\"contract-op\"}");
            assertThat(r7.statusCode()).isEqualTo(202);
            JsonNode startJson = JSON.readTree(r7.body());
            assertMatchesSchema(startJson, "ControlActionResult", schemas);
            String runId = startJson.path("runId").asText();
            coveredOperations.add("POST /executions");

            awaitStatus(http, base, runId, Set.of("PAUSED_FOR_INTERVENTION", "WAITING_FOR_APPROVAL"));

            // 8. GET /executions (+ OpenAPI limit 1..200 bounds)
            HttpResponse<String> r8 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions?projectId=alpha&limit=10", READ_TOKEN, null);
            assertThat(r8.statusCode()).isEqualTo(200);
            assertArrayMatchesSchema(JSON.readTree(r8.body()), "RunSummary", schemas);
            coveredOperations.add("GET /executions");
            assertThat(FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions?limit=0", READ_TOKEN, null).statusCode()).isEqualTo(400);
            assertThat(FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions?limit=201", READ_TOKEN, null).statusCode()).isEqualTo(400);

            // 9. GET /executions/{executionId}
            HttpResponse<String> r9 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions/" + runId, READ_TOKEN, null);
            assertThat(r9.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r9.body()), "RunDetail", schemas);
            coveredOperations.add("GET /executions/{executionId}");

            // 10. GET /executions/{executionId}/dag
            HttpResponse<String> r10 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions/" + runId + "/dag", READ_TOKEN, null);
            assertThat(r10.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r10.body()), "TaskDag", schemas);
            coveredOperations.add("GET /executions/{executionId}/dag");

            // 11. GET /executions/{executionId}/logs (+ limit 1..1000 & afterSequence >= 0)
            HttpResponse<String> r11 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions/" + runId + "/logs?afterSequence=0&limit=50", READ_TOKEN, null);
            assertThat(r11.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r11.body()), "ExecutionLogsPage", schemas);
            coveredOperations.add("GET /executions/{executionId}/logs");
            assertThat(FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions/" + runId + "/logs?afterSequence=-1", READ_TOKEN, null).statusCode())
                    .isEqualTo(400);
            assertThat(FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions/" + runId + "/logs?limit=1001", READ_TOKEN, null).statusCode())
                    .isEqualTo(400);

            // 12. GET /approvals
            HttpResponse<String> r12 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/approvals?projectId=alpha&executionId=" + runId, READ_TOKEN, null);
            assertThat(r12.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r12.body()), "ApprovalQueue", schemas);
            coveredOperations.add("GET /approvals");

            String approvalId = runId + ":TASK-002";

            // 13. POST /approvals/{approvalId}/reject
            HttpResponse<String> r13 = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/approvals/" + approvalId + "/reject",
                    CONTROL_TOKEN,
                    ORIGIN,
                    "{\"decidedBy\":\"qa-lead\",\"comment\":\"Inspecting reject contract\"}");
            assertThat(r13.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r13.body()), "ApprovalActionResult", schemas);
            coveredOperations.add("POST /approvals/{approvalId}/reject");

            // 14. POST /approvals/{approvalId}/approve
            HttpResponse<String> r14 = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/approvals/" + approvalId + "/approve",
                    CONTROL_TOKEN,
                    ORIGIN,
                    "{\"decidedBy\":\"qa-lead\",\"comment\":\"Approved after review\"}");
            assertThat(r14.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r14.body()), "ApprovalActionResult", schemas);
            coveredOperations.add("POST /approvals/{approvalId}/approve");

            // 15. POST /executions/{executionId}/resume
            HttpResponse<String> r15 = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions/" + runId + "/resume",
                    CONTROL_TOKEN,
                    ORIGIN,
                    "{\"ownerId\":\"contract-op\"}");
            assertThat(r15.statusCode()).isEqualTo(202);
            assertMatchesSchema(JSON.readTree(r15.body()), "ControlActionResult", schemas);
            coveredOperations.add("POST /executions/{executionId}/resume");
            awaitStatus(http, base, runId, Set.of("COMPLETED"));

            // 16 & 17. Start an interruptible run for pause + cancel contract verification
            mock.scriptTask(new TaskId("TASK-001"), ScriptedBehavior.awaitCancel());
            HttpResponse<String> interruptible = FlowpilotServerSecurityAndRestTest.postJson(
                    http,
                    base + "/executions",
                    CONTROL_TOKEN,
                    ORIGIN,
                    "{\"projectId\":\"alpha\",\"workflowPath\":\"workflows/hybrid.yaml\","
                            + "\"executionMode\":\"AUTOMATIC\",\"adapterId\":\"mock\",\"ownerId\":\"contract-op\"}");
            assertThat(interruptible.statusCode()).isEqualTo(202);
            String cancelRunId = JSON.readTree(interruptible.body()).path("runId").asText();
            awaitStatus(http, base, cancelRunId, Set.of("RUNNING"));

            HttpResponse<String> r16 = FlowpilotServerSecurityAndRestTest.postEmpty(
                    http, base + "/executions/" + cancelRunId + "/pause", CONTROL_TOKEN, ORIGIN);
            assertThat(r16.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r16.body()), "ControlActionResult", schemas);
            coveredOperations.add("POST /executions/{executionId}/pause");

            HttpResponse<String> r17 = FlowpilotServerSecurityAndRestTest.postEmpty(
                    http, base + "/executions/" + cancelRunId + "/cancel", CONTROL_TOKEN, ORIGIN);
            assertThat(r17.statusCode()).isEqualTo(200);
            assertMatchesSchema(JSON.readTree(r17.body()), "ControlActionResult", schemas);
            coveredOperations.add("POST /executions/{executionId}/cancel");

            // 18. GET /agents
            HttpResponse<String> r18 = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/agents?projectId=alpha", READ_TOKEN, null);
            assertThat(r18.statusCode()).isEqualTo(200);
            assertArrayMatchesSchema(JSON.readTree(r18.body()), "AgentAdapterStatus", schemas);
            coveredOperations.add("GET /agents");

            // 19 (endpoint 18 of 18): GET /events + 405 on POST /events
            HttpResponse<InputStream> sseResp = http.send(
                    HttpRequest.newBuilder(URI.create(base + "/events?projectId=alpha"))
                            .header("Authorization", "Bearer " + READ_TOKEN)
                            .header("Last-Event-ID", "0")
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(sseResp.statusCode()).isEqualTo(200);
            assertThat(sseResp.headers().firstValue("Content-Type").orElse("")).contains("text/event-stream");
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(sseResp.body(), StandardCharsets.UTF_8))) {
                String dataJson = null;
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("data:")) {
                        dataJson = line.substring(5).trim();
                        break;
                    }
                }
                assertThat(dataJson).isNotNull();
                assertMatchesSchema(JSON.readTree(dataJson), "DashboardSseEvent", schemas);
            }
            coveredOperations.add("GET /events");

            HttpResponse<String> eventsPost405 = FlowpilotServerSecurityAndRestTest.postJson(
                    http, base + "/events", CONTROL_TOKEN, ORIGIN, "{}");
            assertThat(eventsPost405.statusCode()).isEqualTo(405);
            assertMatchesSchema(JSON.readTree(eventsPost405.body()), "ErrorResponse", schemas);

            assertThat(coveredOperations).hasSize(19);
        }
    }

    @Test
    void parsesServerCliFlagsAndMergesProjects(@TempDir Path tempDir) throws Exception {
        Path ws1 = FlowpilotServerSecurityAndRestTest.initSampleWorkspace(tempDir.resolve("ws-one"), "proj-one");
        Path ws2 = FlowpilotServerSecurityAndRestTest.initSampleWorkspace(tempDir.resolve("ws-two"), "proj-two");
        Path cfg = tempDir.resolve("server.yaml");
        Files.writeString(cfg, """
                server:
                  host: 127.0.0.1
                  port: 8081
                projects:
                  - id: proj-one
                    workspace: ws-one
                """, StandardCharsets.UTF_8);

        ServerConfig parsed = FlowpilotServer.parseCliArgs(new String[] {
                "--config", cfg.toString(),
                "--host", "127.0.0.1",
                "--port", "8099",
                "--project", "proj-two=" + ws2
        });
        assertThat(parsed.host()).isEqualTo("127.0.0.1");
        assertThat(parsed.port()).isEqualTo(8099);
        assertThat(parsed.projects()).hasSize(2);
        assertThat(parsed.projects().get(0).workspacePath()).isEqualTo(ws1.toAbsolutePath().normalize());
        assertThat(parsed.projects().get(1).workspacePath()).isEqualTo(ws2.toAbsolutePath().normalize());

        assertThatThrownBy(() -> FlowpilotServer.parseCliArgs(new String[] {"--bogus"}))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> FlowpilotServer.parseCliArgs(new String[] {"--project", "invalid-spec"}))
                .isInstanceOf(ConfigurationException.class);
    }

    private static void awaitStatus(HttpClient http, String base, String runId, Set<String> targets) throws Exception {
        java.time.Instant deadline = java.time.Instant.now().plusSeconds(15);
        while (java.time.Instant.now().isBefore(deadline)) {
            HttpResponse<String> r = FlowpilotServerSecurityAndRestTest.get(
                    http, base + "/executions/" + runId, CONTROL_TOKEN, null);
            if (r.statusCode() == 200) {
                String status = JSON.readTree(r.body()).path("run").path("status").asText();
                if (targets.contains(status)) {
                    return;
                }
            }
            Thread.sleep(40);
        }
        throw new AssertionError("Run " + runId + " did not reach " + targets + " within 15s");
    }

    private static void assertArrayMatchesSchema(JsonNode arrayNode, String itemSchemaName, JsonNode schemas) {
        assertThat(arrayNode.isArray()).isTrue();
        assertThat(arrayNode).isNotEmpty();
        for (JsonNode element : arrayNode) {
            assertMatchesSchema(element, itemSchemaName, schemas);
        }
    }

    private static void assertMatchesSchema(JsonNode node, String schemaName, JsonNode schemas) {
        JsonNode schema = schemas.path(schemaName);
        assertThat(schema.isMissingNode()).as("Missing schema: %s", schemaName).isFalse();
        assertObjectMatchesNode(node, schema, schemas, schemaName);
    }

    private static void assertObjectMatchesNode(
            JsonNode node, JsonNode schema, JsonNode allSchemas, String context) {
        if (schema.has("$ref")) {
            String ref = schema.get("$ref").asText();
            String name = ref.substring(ref.lastIndexOf('/') + 1);
            assertObjectMatchesNode(node, allSchemas.path(name), allSchemas, context + "->" + name);
            return;
        }
        if ("object".equals(schema.path("type").asText())) {
            assertThat(node.isObject()).as("%s expected object", context).isTrue();
            for (JsonNode req : schema.path("required")) {
                assertThat(node.has(req.asText()))
                        .as("%s missing required field '%s'", context, req.asText())
                        .isTrue();
            }
            JsonNode props = schema.path("properties");
            Set<String> allowed = new HashSet<>();
            for (Iterator<String> it = props.fieldNames(); it.hasNext(); ) {
                allowed.add(it.next());
            }
            if (schema.path("additionalProperties").isBoolean()
                    && !schema.path("additionalProperties").asBoolean()) {
                for (Iterator<String> it = node.fieldNames(); it.hasNext(); ) {
                    String field = it.next();
                    assertThat(allowed).as("%s contains undocumented field '%s'", context, field).contains(field);
                }
            }
            for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext(); ) {
                Map.Entry<String, JsonNode> field = it.next();
                JsonNode propSchema = props.path(field.getKey());
                if (!propSchema.isMissingNode() && !field.getValue().isNull()) {
                    assertObjectMatchesNode(
                            field.getValue(), propSchema, allSchemas, context + "." + field.getKey());
                }
            }
        } else if ("array".equals(schema.path("type").asText())) {
            assertThat(node.isArray()).as("%s expected array", context).isTrue();
            JsonNode items = schema.path("items");
            if (!items.isMissingNode()) {
                for (int i = 0; i < node.size(); i++) {
                    assertObjectMatchesNode(node.get(i), items, allSchemas, context + "[" + i + "]");
                }
            }
        }
    }

    private static Path locateOpenApiSpec() {
        Path direct = Path.of("docs/09-release/dashboard-openapi-contract.yaml").toAbsolutePath().normalize();
        if (Files.isRegularFile(direct)) {
            return direct;
        }
        Path parent = Path.of("../docs/09-release/dashboard-openapi-contract.yaml").toAbsolutePath().normalize();
        assertThat(parent).exists();
        return parent;
    }
}
