package dev.flowpilot.prompt.context;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.VerificationReport;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.prompt.template.PromptTemplateEngine;
import dev.flowpilot.workspace.document.DocumentRecord;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PromptContextAssemblerTest {

    private static final Instant T0 = Instant.parse("2026-12-14T13:00:00Z");
    private static final Path WORKSPACE = Path.of("D:/workspace/flowpilot-sample");

    private final PromptContextAssembler assembler = new PromptContextAssembler();
    private final PromptTemplateEngine templateEngine = new PromptTemplateEngine();

    @Test
    void matchesGoldenSnapshotForAttempt1InitialPrompt() {
        TaskDefinition task = sampleTask();
        DocumentRecord rule = ruleDoc(
                ".flowpilot/rules/coding-standards.md",
                "Use constructor injection and Java 21 records.");

        PromptContextRequest req = PromptContextRequest.initial(
                new RunId("run-golden-1"),
                task,
                WORKSPACE,
                List.of(rule),
                List.of(
                        new DependencySummary(new TaskId("TASK-099"), "Unrelated", "Should be ignored"),
                        new DependencySummary(new TaskId("TASK-051"), "PromptTemplateEngine", "Implemented {{var}} parser.")
                )
        );

        AssembledPromptContext context = assembler.assemble(req);
        String rendered = normalizeLf(templateEngine.renderTemplate(sampleTemplate(), context.toTemplateVariables()));

        String expectedSnapshot = """
                # FLOWPILOT TASK EXECUTION PROMPT
                Run: run-golden-1 | Task: TASK-052 | Attempt: 1/3 | Root: D:/workspace/flowpilot-sample
                ## Objective
                **Title:** PromptContextAssembler
                **Phase:** PHASE-05 | **Priority:** HIGH | **Mode:** AUTOMATIC

                Assemble prompt context cleanly.
                ## Scope
                Context gathering inside flowpilot-prompt.
                ## Instructions
                1. Extract TaskDefinition fields.
                2. Inject failure logs on retry.
                ## Technical Requirements
                Use SecretRedactor on all prompt inputs.
                ## Constraints
                Never expose secret tokens.

                #### Acceptance Criteria
                - Golden snapshot matches cleanly.
                ## Active Rules
                ### Rule: `.flowpilot/rules/coding-standards.md` (sha256: `%s`)
                Use constructor injection and Java 21 records.
                ## Prior Context and Failures
                ### Completed Direct Dependencies
                - **TASK-051 (PromptTemplateEngine):** Implemented {{var}} parser.
                ## Expected Files
                - flowpilot-prompt/PromptContextAssembler.java
                ## Verification Commands
                - `mvn -pl flowpilot-prompt test`
                """.formatted(rule.sha256Checksum().substring(0, 12)).stripTrailing();

        assertThat(rendered.stripTrailing()).isEqualTo(expectedSnapshot);
    }

    @Test
    void matchesGoldenSnapshotForAttempt2RetryWith80LineCapAndSecretRedaction() {
        TaskDefinition task = sampleTask();
        DocumentRecord rule = ruleDoc(
                ".flowpilot/rules/security-policy.md",
                "Never leak Authorization: Bearer sk-live-secret1234567890abcd in output.");

        List<String> logLines = new java.util.ArrayList<>(105);
        IntStream.rangeClosed(1, 105).forEach(i -> logLines.add("log-line-" + i));
        logLines.set(99, "FAIL error token=ghp_1234567890abcdefghijklmnopqr on line 100");
        String rawFailureLog = String.join("\r\n", logLines) + "\r\n";

        VerificationReport failedReport = VerificationReport.fromChecks(
                task.id(),
                1,
                List.of(
                        CheckResult.pass("compile", "OK"),
                        CheckResult.fail("mvn-test", "Assertion failed; password=\"SuperSecret99!\"")
                ),
                T0
        );

        PromptContextRequest req = new PromptContextRequest(
                new RunId("run-golden-2"),
                task,
                2,
                3,
                WORKSPACE,
                List.of(rule),
                List.of(new DependencySummary(new TaskId("TASK-051"), "PromptTemplateEngine", "Ready")),
                Optional.of(failedReport),
                Optional.of(rawFailureLog)
        );

        AssembledPromptContext context = assembler.assemble(req);
        String rendered = normalizeLf(templateEngine.renderTemplate(sampleTemplate(), context.toTemplateVariables()));

        assertThat(rendered)
                .doesNotContain("sk-live-secret1234567890abcd")
                .doesNotContain("ghp_1234567890abcdefghijklmnopqr")
                .doesNotContain("SuperSecret99!")
                .contains(SecretRedactor.REDACTION_MARKER)
                .contains("Previous verification for attempt 1 FAILED (1 failed check(s)):")
                .contains("- [FAIL] `mvn-test`: Assertion failed; password=\"" + SecretRedactor.REDACTION_MARKER + "\"")
                .contains("[... truncated 25 earlier line(s); showing last 80 lines ...]")
                .contains("log-line-26")
                .doesNotContain("log-line-25\n")
                .contains("FAIL error token=" + SecretRedactor.REDACTION_MARKER + " on line 100")
                .contains("log-line-105");
    }

    @Test
    void ignoresRetryDiagnosticsOnAttempt1AndIsDeterministicAcrossRepeatedCalls() {
        TaskDefinition task = sampleTask();
        PromptContextRequest req = new PromptContextRequest(
                new RunId("run-det"),
                task,
                1,
                2,
                WORKSPACE,
                List.of(),
                List.of(),
                Optional.empty(),
                Optional.of("stale error that must not appear on attempt 1")
        );

        AssembledPromptContext first = assembler.assemble(req);
        AssembledPromptContext second = assembler.assemble(req);

        assertThat(first).isEqualTo(second);
        assertThat(first.retryFailureDetails()).isEmpty();
        assertThat(first.formatPriorContextAndFailures()).doesNotContain("stale error");
    }

    @Test
    void preservesAndNormalizesWindowsDriveAbsolutePathsAcrossPlatforms() {
        assertThat(PromptContextAssembler.normalizeWorkspaceRootPath(Path.of("D:/workspace/flowpilot-sample")))
                .isEqualTo("D:/workspace/flowpilot-sample");
        assertThat(PromptContextAssembler.normalizeWorkspaceRootPath(Path.of("D:\\workspace\\nested\\..\\flowpilot-sample\\.")))
                .isEqualTo("D:/workspace/flowpilot-sample");
        assertThat(PromptContextAssembler.normalizeWorkspaceRootPath(Path.of("C:/../")))
                .isEqualTo("C:/");

        AssembledPromptContext context = assembler.assemble(PromptContextRequest.initial(
                new RunId("run-win-path"),
                sampleTask(),
                Path.of("D:\\workspace\\sub\\..\\flowpilot-sample"),
                List.of(),
                List.of()
        ));
        String rendered = normalizeLf(templateEngine.renderTemplate(sampleTemplate(), context.toTemplateVariables()));

        assertThat(context.workspaceRoot()).isEqualTo("D:/workspace/flowpilot-sample");
        assertThat(rendered).contains("Root: D:/workspace/flowpilot-sample\n");
    }

    @Test
    void preservesAndNormalizesUnixAbsolutePathsAcrossPlatforms() {
        assertThat(PromptContextAssembler.normalizeWorkspaceRootPath(Path.of("/workspace/flowpilot-sample")))
                .isEqualTo("/workspace/flowpilot-sample");
        assertThat(PromptContextAssembler.normalizeWorkspaceRootPath(Path.of("/opt/projects/../flowpilot-sample/.")))
                .isEqualTo("/opt/flowpilot-sample");
        assertThat(PromptContextAssembler.normalizeWorkspaceRootPath(Path.of("/../")))
                .isEqualTo("/");

        AssembledPromptContext context = assembler.assemble(PromptContextRequest.initial(
                new RunId("run-unix-path"),
                sampleTask(),
                Path.of("/var/builds/./flowpilot-sample/../app"),
                List.of(),
                List.of()
        ));
        String rendered = normalizeLf(templateEngine.renderTemplate(sampleTemplate(), context.toTemplateVariables()));

        assertThat(context.workspaceRoot()).isEqualTo("/var/builds/app");
        assertThat(rendered).contains("Root: /var/builds/app\n");
    }

    @Test
    void resolvesRelativeWorkspacePathsAgainstWorkingDirectoryWithForwardSlashes() {
        Path relative = Path.of("sub/../relative-ws");
        String expected = Path.of("").toAbsolutePath().normalize().resolve(relative).normalize()
                .toString().replace('\\', '/');

        assertThat(PromptContextAssembler.normalizeWorkspaceRootPath(relative)).isEqualTo(expected);

        AssembledPromptContext context = assembler.assemble(PromptContextRequest.initial(
                new RunId("run-rel-path"),
                sampleTask(),
                relative,
                List.of(),
                List.of()
        ));
        String rendered = normalizeLf(templateEngine.renderTemplate(sampleTemplate(), context.toTemplateVariables()));

        assertThat(context.workspaceRoot()).isEqualTo(expected);
        assertThat(rendered).contains("Root: " + expected + "\n");
    }

    private static TaskDefinition sampleTask() {
        return new TaskDefinition(
                new TaskId("TASK-052"),
                "PromptContextAssembler",
                "PHASE-05",
                Priority.HIGH,
                List.of(new TaskId("TASK-051")),
                ExecutionMode.AUTOMATIC,
                2,
                300,
                "Assemble prompt context cleanly.",
                List.of("flowpilot-prompt/PromptContextAssembler.java"),
                List.of("Golden snapshot matches cleanly."),
                List.of("mvn -pl flowpilot-prompt test"),
                Map.of(
                        "scope", "Context gathering inside flowpilot-prompt.",
                        "instructions", "1. Extract TaskDefinition fields.\n2. Inject failure logs on retry.",
                        "technical_requirements", "Use SecretRedactor on all prompt inputs.",
                        "constraints", "Never expose secret tokens."
                )
        );
    }

    private static DocumentRecord ruleDoc(String relPath, String content) {
        try {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            return new DocumentRecord(relPath, DocumentRecord.DocumentCategory.RULE, content, sha, bytes.length);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String sampleTemplate() {
        return """
                # FLOWPILOT TASK EXECUTION PROMPT
                Run: {{run_id}} | Task: {{task_id}} | Attempt: {{attempt_number}}/{{max_attempts}} | Root: {{workspace_root}}
                ## Objective
                {{task_objective}}
                ## Scope
                {{task_scope}}
                ## Instructions
                {{task_instructions}}
                ## Technical Requirements
                {{task_technical_requirements}}
                ## Constraints
                {{task_constraints}}
                ## Active Rules
                {{active_rules}}
                ## Prior Context and Failures
                {{prior_context_and_failures}}
                ## Expected Files
                {{expected_files}}
                ## Verification Commands
                {{verification_commands}}""";
    }

    private static String normalizeLf(String text) {
        return text.replace("\r\n", "\n").replace("\r", "\n");
    }
}
