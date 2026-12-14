package dev.flowpilot.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.prompt.budget.TokenBudgeter;
import dev.flowpilot.prompt.context.DependencySummary;
import dev.flowpilot.prompt.context.PromptContextRequest;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.document.DocumentRecord;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DefaultPromptEngineTest {

    private static final Instant T0 = Instant.parse("2026-12-14T14:00:00Z");

    @Test
    void rendersAgainstRealRepoProjectAndProducesIdenticalHashesAcrossLineEndingsAndRepeatedRuns() {
        Path repoRoot = locateRepoRoot();
        ProjectConfig config = new ProjectManager().loadProject(repoRoot);
        DocumentManager docManager = new DocumentManager();
        List<DocumentRecord> activeRules = docManager.loadActiveRules(config);
        DefaultPromptEngine engine = new DefaultPromptEngine(docManager, Clock.fixed(T0, ZoneOffset.UTC));

        TaskDefinition task = taskWithRichContext(List.of(new TaskId("TASK-052")));
        PromptContextRequest req = PromptContextRequest.initial(
                new RunId("run-det-1"),
                task,
                repoRoot,
                activeRules,
                List.of(new DependencySummary(new TaskId("TASK-052"), "Assembler", "Assembled context safely."))
        );

        RenderedPrompt run1 = engine.render(config, req);
        RenderedPrompt run2 = engine.render(config, req);

        assertThat(run1).isEqualTo(run2);
        assertThat(run1.content()).doesNotContain("\r");
        assertThat(run1.sha256Hash()).matches("^[0-9a-f]{64}$");
        assertThat(run1.estimatedTokens()).isPositive();

        // Identical template with CRLF line endings must normalize to LF and emit the identical SHA-256 hash
        String lfTemplate = docManager.loadTemplate(config, "prompt-template").replace("\r\n", "\n");
        String crlfTemplate = lfTemplate.replace("\n", "\r\n");
        RenderedPrompt fromLf = engine.renderWithTemplate(lfTemplate, req, config.defaults().maxPromptTokens());
        RenderedPrompt fromCrlf = engine.renderWithTemplate(crlfTemplate, req, config.defaults().maxPromptTokens());

        assertThat(fromLf.sha256Hash()).isEqualTo(fromCrlf.sha256Hash());
        assertThat(fromLf.content()).isEqualTo(fromCrlf.content());
    }

    @Test
    void trimsP3ThenP2ThenP1UnderTightBudgetWhileNeverTruncatingP0Sections() {
        Path repoRoot = locateRepoRoot();
        String template = new DocumentManager().loadTemplate(repoRoot, "prompt-template");
        DefaultPromptEngine engine = new DefaultPromptEngine(new DocumentManager(), Clock.fixed(T0, ZoneOffset.UTC));

        TaskDefinition task = taskWithRichContext(List.of(new TaskId("TASK-051"), new TaskId("TASK-052")));
        String bloatedRuleText = "Always check null safety. ".repeat(180);
        List<DocumentRecord> rules = List.of(
                ruleDoc(".flowpilot/rules/r1.md", bloatedRuleText),
                ruleDoc(".flowpilot/rules/r2.md", bloatedRuleText)
        );
        List<DependencySummary> deps = List.of(
                new DependencySummary(new TaskId("TASK-051"), "Old Dep 1", "Summary 1 ".repeat(60)),
                new DependencySummary(new TaskId("TASK-052"), "Newer Dep 2", "Summary 2 ".repeat(60))
        );

        PromptContextRequest req = PromptContextRequest.initial(
                new RunId("run-budget"),
                task,
                Path.of("D:/workspace/flowpilot"),
                rules,
                deps
        );

        TokenBudgeter budgeter = new TokenBudgeter();
        // First compute pure P0-only floor budget (template with minimal P1/P2/P3), then allow modest room above P0
        PromptContextRequest minimalReq = PromptContextRequest.initial(
                new RunId("run-budget"), task, Path.of("D:/workspace/flowpilot"), List.of(), List.of());
        RenderedPrompt unbloated = engine.renderWithTemplate(template, minimalReq, 20000);
        int budget = unbloated.estimatedTokens() + 20;

        RenderedPrompt trimmed = engine.renderWithTemplate(template, req, budget);

        assertThat(trimmed.estimatedTokens()).isLessThanOrEqualTo(budget);
        // P0 must remain 100% intact
        assertThat(trimmed.content())
                .contains("Implement core P0 objective precisely.")
                .contains("- Never drop P0 constraints or verification commands.")
                .contains("- Criterion P0-A must pass.")
                .contains("- `mvn -pl flowpilot-prompt test`")
                .doesNotContain("Summary 1 Summary 1 Summary 1")
                .doesNotContain("Always check null safety. Always check null safety. Always check null safety.");
    }

    @Test
    void failsFastWhenP0MandatoryContentAloneExceedsHardTokenBudget() {
        Path repoRoot = locateRepoRoot();
        String template = new DocumentManager().loadTemplate(repoRoot, "prompt-template");
        DefaultPromptEngine engine = new DefaultPromptEngine(new DocumentManager(), Clock.fixed(T0, ZoneOffset.UTC));

        TaskDefinition hugeObjectiveTask = new TaskDefinition(
                new TaskId("TASK-053"),
                "Oversized P0 Objective",
                "PHASE-05",
                Priority.HIGH,
                List.of(),
                ExecutionMode.AUTOMATIC,
                1,
                300,
                "Critical immutable P0 requirement ".repeat(150),
                List.of(),
                List.of("P0 acceptance guarantee"),
                List.of("mvn test"),
                Map.of()
        );
        PromptContextRequest req = PromptContextRequest.initial(
                new RunId("run-p0-overflow"),
                hugeObjectiveTask,
                Path.of("D:/workspace/flowpilot"),
                List.of(),
                List.of()
        );

        assertThatThrownBy(() -> engine.renderWithTemplate(template, req, 100))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Mandatory P0 prompt content alone requires")
                .hasMessageContaining("max_prompt_tokens=100");
    }

    private static TaskDefinition taskWithRichContext(List<TaskId> deps) {
        return new TaskDefinition(
                new TaskId("TASK-053"),
                "TokenBudgeter and PromptEngine",
                "PHASE-05",
                Priority.MEDIUM,
                deps,
                ExecutionMode.AUTOMATIC,
                2,
                300,
                "Implement core P0 objective precisely.",
                List.of("flowpilot-prompt/TokenBudgeter.java", "flowpilot-prompt/DefaultPromptEngine.java"),
                List.of("Criterion P0-A must pass."),
                List.of("mvn -pl flowpilot-prompt test"),
                Map.of(
                        "scope", "Prompt budgeting inside flowpilot-prompt module.",
                        "instructions", "1. Trim P3 before P2 and P1.\n2. Never truncate P0 sections.",
                        "technical_requirements", "Compute SHA-256 over normalized LF UTF-8 text.",
                        "constraints", "- Never drop P0 constraints or verification commands."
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

    private static Path locateRepoRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null && !Files.exists(current.resolve(".flowpilot").resolve("project.yaml"))) {
            current = current.getParent();
        }
        if (current == null) {
            throw new IllegalStateException("Could not locate repository root");
        }
        return current;
    }
}
