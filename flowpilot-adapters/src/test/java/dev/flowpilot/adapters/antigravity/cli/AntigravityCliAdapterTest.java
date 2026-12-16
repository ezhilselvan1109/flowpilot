package dev.flowpilot.adapters.antigravity.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TokenUsage;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.domain.spi.AgentEventListener;
import dev.flowpilot.domain.spi.ExecutionHandle;
import dev.flowpilot.domain.spi.ExecutionRequest;
import dev.flowpilot.domain.spi.HealthStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AntigravityCliAdapterTest {

    private static final Instant T0 = Instant.parse("2026-12-14T19:40:00Z");

    @Test
    void streamsGenuineCapturedFixtureEventsAndValidatesFlagsAndUsage(@TempDir Path tempDir) throws Exception {
        Path classesDir = compileFakeAgyCli(tempDir);
        Path ws = Files.createDirectories(tempDir.resolve("workspace"));
        Path argsCapture = tempDir.resolve("captured-args.txt");
        Path fixturePath = Path.of("src/test/resources/fixtures/agy-stream-sample.ndjson")
                .toAbsolutePath().normalize();
        assertThat(Files.isRegularFile(fixturePath)).isTrue();

        AntigravityCliAdapter adapter = new AntigravityCliAdapter(
                fakeAgyPrefix(classesDir, "STREAM_FIXTURE", fixturePath.toString(), argsCapture.toString()),
                new StreamJsonParser(),
                new SecretRedactor(),
                AntigravityCliAdapter.DEFAULT_MAX_INLINE_PROMPT_CHARS,
                Clock.fixed(T0, ZoneOffset.UTC));

        HealthStatus health = adapter.checkHealth();
        assertThat(health.healthy()).isTrue();
        assertThat(health.summary()).contains("1.5.30-fake");

        RecordingListener listener = new RecordingListener();
        ExecutionRequest request = new ExecutionRequest(
                "run-cli-62",
                new TaskId("TASK-062"),
                "run-cli-62:TASK-062:1",
                renderedPrompt("TASK-062", 1, "Reply PONG"),
                ws,
                Duration.ofSeconds(15),
                true,
                "conv-abc-123",
                "gemini-2.5-pro");

        ExecutionHandle handle = adapter.submit(request, listener);
        AgentOutcome outcome = handle.awaitCompletion();

        assertThat(outcome).isInstanceOf(AgentOutcome.Success.class);
        AgentOutcome.Success success = (AgentOutcome.Success) outcome;
        assertThat(success.rawOutput()).isEqualTo("PONG\n");
        assertThat(success.usage()).isEqualTo(new TokenUsage(11512, 29, 11541));
        assertThat(listener.textDeltas).containsExactly("PONG", "\n");
        assertThat(listener.completed.get()).isEqualTo(outcome);

        List<String> capturedArgs = Files.readAllLines(argsCapture, StandardCharsets.UTF_8);
        assertThat(capturedArgs).contains(
                "--output-format", "stream-json",
                "--disable-slash-commands",
                "--sandbox",
                "--add-dir", ws.toRealPath().toString(),
                "--conversation", "conv-abc-123",
                "--model", "gemini-2.5-pro",
                "--print=Reply PONG");
    }

    @Test
    void stagesLongPromptIntoTempWorkspaceFileAndCleansUpOnCompletion(@TempDir Path tempDir) throws Exception {
        Path classesDir = compileFakeAgyCli(tempDir);
        Path ws = Files.createDirectories(tempDir.resolve("workspace-long"));
        Path argsCapture = tempDir.resolve("long-args.txt");

        AntigravityCliAdapter adapter = new AntigravityCliAdapter(
                fakeAgyPrefix(classesDir, "CHECK_TEMP_PROMPT", ws.toRealPath().toString(), argsCapture.toString()),
                new StreamJsonParser(),
                new SecretRedactor(),
                128,
                Clock.fixed(T0, ZoneOffset.UTC));

        String largePrompt = "SECTION\n" + "x".repeat(600);
        ExecutionRequest request = new ExecutionRequest(
                "run-long",
                new TaskId("TASK-062"),
                "run-long:TASK-062:1",
                renderedPrompt("TASK-062", 1, largePrompt),
                ws,
                Duration.ofSeconds(15),
                true,
                null,
                null);

        AgentOutcome outcome = adapter.submit(request, new RecordingListener()).awaitCompletion();
        assertThat(outcome).isInstanceOf(AgentOutcome.Success.class);

        List<String> args = Files.readAllLines(argsCapture, StandardCharsets.UTF_8);
        assertThat(args).anyMatch(a -> a.startsWith("--print=Read and execute the complete task instructions stored in `.flowpilot/tmp-prompts/"));
        // Verify temp prompt file was cleaned up in finally
        Path tmpPromptsDir = ws.resolve(".flowpilot/tmp-prompts");
        if (Files.exists(tmpPromptsDir)) {
            try (var stream = Files.list(tmpPromptsDir)) {
                assertThat(stream.toList()).isEmpty();
            }
        }
    }

    @Test
    void stagesShortQuotedAndMultilinePromptsIntoTempFileOnWindows(@TempDir Path tempDir) throws Exception {
        Path classesDir = compileFakeAgyCli(tempDir);
        Path ws = Files.createDirectories(tempDir.resolve("workspace-win-quotes"));
        boolean isWindows = System.getProperty("os.name", "")
                .toLowerCase(java.util.Locale.ROOT)
                .contains("win");

        List<String> specialPrompts = List.of(
                "Create output with \"exact quotes\" cleanly",
                "Line 1\nLine 2 with \"quoted\" text",
                "Windows CRLF\r\nSecond line");

        for (int i = 0; i < specialPrompts.size(); i++) {
            String promptText = specialPrompts.get(i);
            Path expectedFile = tempDir.resolve("expected-" + i + ".txt");
            Files.writeString(expectedFile, promptText, StandardCharsets.UTF_8);
            Path argsCapture = tempDir.resolve("win-args-" + i + ".txt");

            String mode = isWindows ? "VERIFY_TEMP_CONTENT" : "CHECK_INLINE_OK";
            String arg1 = isWindows ? ws.toRealPath().toString() : expectedFile.toString();
            AntigravityCliAdapter adapter = new AntigravityCliAdapter(
                    fakeAgyPrefix(classesDir, mode, arg1, argsCapture.toString()),
                    new StreamJsonParser(),
                    new SecretRedactor(),
                    AntigravityCliAdapter.DEFAULT_MAX_INLINE_PROMPT_CHARS,
                    Clock.fixed(T0, ZoneOffset.UTC));

            ExecutionRequest request = new ExecutionRequest(
                    "run-special-" + i,
                    new TaskId("TASK-062"),
                    "run-special-" + i + ":TASK-062:1",
                    renderedPrompt("TASK-062", i + 1, promptText),
                    ws,
                    Duration.ofSeconds(15),
                    true,
                    null,
                    null);

            AgentOutcome outcome = adapter.submit(request, new RecordingListener()).awaitCompletion();
            assertThat(outcome).isInstanceOf(AgentOutcome.Success.class);

            String capturedRaw = Files.readString(argsCapture, StandardCharsets.UTF_8);
            if (isWindows) {
                assertThat(capturedRaw)
                        .contains("--print=Read and execute the complete task instructions stored in `.flowpilot/tmp-prompts/");
                Path tmpPromptsDir = ws.resolve(".flowpilot/tmp-prompts");
                if (Files.exists(tmpPromptsDir)) {
                    try (var stream = Files.list(tmpPromptsDir)) {
                        assertThat(stream.toList()).isEmpty();
                    }
                }
            } else {
                assertThat(capturedRaw).contains("--print=" + promptText);
                assertThat(Files.exists(ws.resolve(".flowpilot/tmp-prompts"))).isFalse();
            }
        }
    }

    @Test
    void handlesNonZeroExitMalformedOutputConcurrentFloodAndSecretRedaction(@TempDir Path tempDir) throws Exception {
        Path classesDir = compileFakeAgyCli(tempDir);
        Path ws = Files.createDirectories(tempDir.resolve("workspace-err"));

        // 1. Non-zero exit + error event + secret in stderr/error payload
        AntigravityCliAdapter errAdapter = new AntigravityCliAdapter(
                fakeAgyPrefix(classesDir, "ERROR_WITH_SECRET", "", ""),
                new StreamJsonParser(),
                new SecretRedactor(),
                1024,
                Clock.fixed(T0, ZoneOffset.UTC));
        AgentOutcome errOutcome = errAdapter.submit(simpleRequest(ws, Duration.ofSeconds(10)), new RecordingListener())
                .awaitCompletion();
        assertThat(errOutcome).isInstanceOf(AgentOutcome.Failure.class);
        AgentOutcome.Failure failure = (AgentOutcome.Failure) errOutcome;
        assertThat(failure.errorCode()).isEqualTo("CLI_EXECUTION_FAILED");
        assertThat(failure.message())
                .contains(SecretRedactor.REDACTION_MARKER)
                .doesNotContain("sk-fakeCliSecret123456789", "ghp_secretErrToken123456");

        // 2. Malformed NDJSON without terminal result fails safely
        AntigravityCliAdapter badAdapter = new AntigravityCliAdapter(
                fakeAgyPrefix(classesDir, "MALFORMED_STREAM", "", ""),
                new StreamJsonParser(),
                new SecretRedactor(),
                1024,
                Clock.fixed(T0, ZoneOffset.UTC));
        AgentOutcome malformed = badAdapter.submit(simpleRequest(ws, Duration.ofSeconds(10)), new RecordingListener())
                .awaitCompletion();
        assertThat(malformed).isInstanceOf(AgentOutcome.Failure.class);
        assertThat(((AgentOutcome.Failure) malformed).errorCode()).isEqualTo("MALFORMED_OUTPUT");

        // 3. Large interleaved stdout (>128KB) and stderr (>128KB) does not deadlock pipes
        AntigravityCliAdapter floodAdapter = new AntigravityCliAdapter(
                fakeAgyPrefix(classesDir, "PIPE_FLOOD", "", ""),
                new StreamJsonParser(),
                new SecretRedactor(),
                1024,
                Clock.fixed(T0, ZoneOffset.UTC));
        AgentOutcome flood = floodAdapter.submit(simpleRequest(ws, Duration.ofSeconds(15)), new RecordingListener())
                .awaitCompletion();
        assertThat(flood).isInstanceOf(AgentOutcome.Success.class);
    }

    @Test
    void enforcesTimeoutAndCancellationTerminatingChildProcess(@TempDir Path tempDir) throws Exception {
        Path classesDir = compileFakeAgyCli(tempDir);
        Path ws = Files.createDirectories(tempDir.resolve("workspace-cancel"));

        AntigravityCliAdapter adapter = new AntigravityCliAdapter(
                fakeAgyPrefix(classesDir, "SLEEP_FOREVER", "", ""),
                new StreamJsonParser(),
                new SecretRedactor(),
                1024,
                Clock.fixed(T0, ZoneOffset.UTC));

        // 1. Timeout handling
        AgentOutcome timedOut = adapter.submit(simpleRequest(ws, Duration.ofMillis(350)), new RecordingListener())
                .awaitCompletion();
        assertThat(timedOut).isInstanceOf(AgentOutcome.Failure.class);
        assertThat(((AgentOutcome.Failure) timedOut).errorCode()).isEqualTo("TIMEOUT");

        // 2. Explicit cancel(handle)
        ExecutionHandle handle = adapter.submit(simpleRequest(ws, Duration.ofSeconds(30)), new RecordingListener());
        Thread.sleep(150);
        adapter.cancel(handle);
        AgentOutcome cancelled = handle.awaitCompletion();
        assertThat(cancelled).isInstanceOf(AgentOutcome.Cancelled.class);
    }

    @Test
    void serviceLoaderDiscoversAntigravityCliAdapter() {
        List<AgentAdapter> discovered = ServiceLoader.load(AgentAdapter.class).stream()
                .map(ServiceLoader.Provider::get)
                .toList();
        assertThat(discovered)
                .extracting(AgentAdapter::adapterId)
                .contains(AntigravityCliAdapter.ADAPTER_ID);
    }

    private static List<String> fakeAgyPrefix(Path classesDir, String mode, String arg1, String arg2) {
        String javaExe = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String safe1 = (arg1 == null || arg1.isBlank()) ? "NONE" : arg1;
        String safe2 = (arg2 == null || arg2.isBlank()) ? "NONE" : arg2;
        return List.of(javaExe, "-cp", classesDir.toString(), "FakeAgyCli", mode, safe1, safe2);
    }

    private static Path compileFakeAgyCli(Path tempDir) throws IOException {
        Path src = tempDir.resolve("FakeAgyCli.java");
        Path outDir = Files.createDirectories(tempDir.resolve("fake-classes"));
        String code = """
                import java.io.IOException;
                import java.nio.charset.StandardCharsets;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.util.ArrayList;
                import java.util.Arrays;
                import java.util.List;

                public class FakeAgyCli {
                    public static void main(String[] args) throws Exception {
                        if (args.length > 0 && "--version".equals(args[args.length - 1])) {
                            System.out.println("1.5.30-fake");
                            return;
                        }
                        String mode = args[0];
                        String arg1 = args.length > 1 ? args[1] : "";
                        String arg2 = args.length > 2 ? args[2] : "";
                        List<String> cliFlags = args.length > 3
                                ? Arrays.asList(args).subList(3, args.length)
                                : List.of();
                        if (!arg2.isBlank() && !"NONE".equals(arg2)) {
                            Files.write(Path.of(arg2), cliFlags, StandardCharsets.UTF_8);
                        }
                        switch (mode) {
                            case "STREAM_FIXTURE" -> {
                                List<String> lines = Files.readAllLines(Path.of(arg1), StandardCharsets.UTF_8);
                                for (String l : lines) {
                                    System.out.println(l);
                                }
                            }
                            case "CHECK_TEMP_PROMPT" -> {
                                Path ws = Path.of(arg1);
                                Path tmpDir = ws.resolve(".flowpilot").resolve("tmp-prompts");
                                boolean foundFile = false;
                                try (var s = Files.list(tmpDir)) {
                                    foundFile = s.findAny().isPresent();
                                }
                                if (!foundFile) {
                                    System.err.println("Missing temp prompt file");
                                    System.exit(2);
                                }
                                System.out.println("{\\"event\\":\\"result\\",\\"result\\":{\\"conversation_id\\":\\"conv-long\\",\\"status\\":\\"SUCCESS\\",\\"response\\":\\"LONG_OK\\",\\"usage\\":{\\"input_tokens\\":50,\\"output_tokens\\":10,\\"total_tokens\\":60}}}");
                            }
                            case "VERIFY_TEMP_CONTENT" -> {
                                Path ws = Path.of(arg1);
                                Path tmpDir = ws.resolve(".flowpilot").resolve("tmp-prompts");
                                List<Path> stagedFiles;
                                try (var s = Files.list(tmpDir)) {
                                    stagedFiles = s.toList();
                                }
                                if (stagedFiles.size() != 1) {
                                    System.err.println("Expected 1 temp prompt file, found " + stagedFiles.size());
                                    System.exit(2);
                                }
                                String staged = Files.readString(stagedFiles.get(0), StandardCharsets.UTF_8);
                                Path expected = Path.of(arg2.replace("win-args-", "expected-"));
                                String expectedText = Files.readString(expected, StandardCharsets.UTF_8);
                                if (!staged.equals(expectedText)) {
                                    System.err.println("Staged content mismatch");
                                    System.exit(3);
                                }
                                System.out.println("{\\"event\\":\\"result\\",\\"result\\":{\\"conversation_id\\":\\"conv-win\\",\\"status\\":\\"SUCCESS\\",\\"response\\":\\"WIN_STAGED_OK\\",\\"usage\\":{\\"input_tokens\\":40,\\"output_tokens\\":8,\\"total_tokens\\":48}}}");
                            }
                            case "CHECK_INLINE_OK" -> {
                                String expected = Files.readString(Path.of(arg1), StandardCharsets.UTF_8);
                                String printArg = cliFlags.stream()
                                        .filter(f -> f.startsWith("--print="))
                                        .findFirst()
                                        .orElse("");
                                if (!("--print=" + expected).equals(printArg)) {
                                    System.err.println("Inline prompt mismatch");
                                    System.exit(4);
                                }
                                System.out.println("{\\"event\\":\\"result\\",\\"result\\":{\\"conversation_id\\":\\"conv-inline\\",\\"status\\":\\"SUCCESS\\",\\"response\\":\\"INLINE_OK\\",\\"usage\\":{\\"input_tokens\\":30,\\"output_tokens\\":6,\\"total_tokens\\":36}}}");
                            }
                            case "ERROR_WITH_SECRET" -> {
                                System.err.println("fatal: token ghp_secretErrToken123456 rejected");
                                System.out.println("{\\"event\\":\\"result\\",\\"result\\":{\\"conversation_id\\":\\"conv-err\\",\\"status\\":\\"ERROR\\",\\"response\\":\\"\\",\\"error\\":\\"Invalid key sk-fakeCliSecret123456789\\",\\"usage\\":{\\"input_tokens\\":0,\\"output_tokens\\":0,\\"total_tokens\\":0}}}");
                                System.exit(1);
                            }
                            case "MALFORMED_STREAM" -> {
                                System.out.println("{not valid json");
                                System.out.println("warning: non-json noise");
                            }
                            case "PIPE_FLOOD" -> {
                                String pad = "A".repeat(1024);
                                for (int i = 0; i < 140; i++) {
                                    System.err.println("ERR-" + i + "-" + pad);
                                    System.out.println("{\\"event\\":\\"step_update\\",\\"step_update\\":{\\"step_index\\":1,\\"state\\":\\"ACTIVE\\",\\"step_type\\":\\"thought\\",\\"thought_delta\\":\\"T\\"}}");
                                }
                                System.out.println("{\\"event\\":\\"result\\",\\"result\\":{\\"conversation_id\\":\\"conv-flood\\",\\"status\\":\\"SUCCESS\\",\\"response\\":\\"FLOOD_OK\\",\\"usage\\":{\\"input_tokens\\":10,\\"output_tokens\\":5,\\"total_tokens\\":15}}}");
                            }
                            case "SLEEP_FOREVER" -> {
                                Thread.sleep(60_000);
                            }
                            default -> throw new IllegalArgumentException("Unknown mode: " + mode);
                        }
                    }
                }
                """;
        Files.writeString(src, code, StandardCharsets.UTF_8);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).isNotNull();
        int rc = compiler.run(null, null, null, "-d", outDir.toString(), src.toString());
        assertThat(rc).isZero();
        return outDir;
    }

    private static ExecutionRequest simpleRequest(Path ws, Duration timeout) {
        return new ExecutionRequest(
                "run-test",
                new TaskId("TASK-062"),
                "run-test:TASK-062:1",
                renderedPrompt("TASK-062", 1, "Execute task"),
                ws,
                timeout,
                true,
                null,
                null);
    }

    private static RenderedPrompt renderedPrompt(String taskId, int attempt, String content) {
        try {
            String hex = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
            return new RenderedPrompt(
                    "prompt-" + taskId + "-" + attempt,
                    new TaskId(taskId),
                    attempt,
                    content,
                    hex,
                    Math.max(1, content.length() / 4),
                    T0);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static final class RecordingListener implements AgentEventListener {

        final List<String> textDeltas = new CopyOnWriteArrayList<>();
        final List<String> thoughtDeltas = new CopyOnWriteArrayList<>();
        final AtomicReference<AgentOutcome> completed = new AtomicReference<>();

        @Override
        public void onTextDelta(String delta) {
            textDeltas.add(delta);
        }

        @Override
        public void onThoughtDelta(String delta) {
            thoughtDeltas.add(delta);
        }

        @Override
        public void onToolCall(String toolName, String summary) {
        }

        @Override
        public void onCompleted(AgentOutcome outcome) {
            completed.set(outcome);
        }
    }
}
