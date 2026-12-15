package dev.flowpilot.prompt.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptTemplateEngineTest {

    private final PromptTemplateEngine engine = new PromptTemplateEngine();

    @Test
    void rendersRepositoryPromptTemplateWithAllStandardPlaceholders() {
        Path repoRoot = locateRepoRoot();
        String rawTemplate = engine.loadTemplate(repoRoot);
        assertThat(engine.extractPlaceholders(rawTemplate))
                .containsExactlyInAnyOrderElementsOf(PromptTemplateEngine.STANDARD_PLACEHOLDERS);

        Map<String, String> vars = fullStandardVariables();
        String rendered = engine.render(repoRoot, vars);

        assertThat(rendered)
                .contains("# FLOWPILOT TASK EXECUTION PROMPT")
                .contains("run-051")
                .contains("TASK-051")
                .contains("1` of `3")
                .contains("Implement PromptTemplateEngine cleanly")
                .doesNotContain("{{run_id}}")
                .doesNotContain("{{verification_commands}}");
    }

    @Test
    void preservesDollarSignsBackslashesUnicodeMultilineAndLiteralBracesSafely() {
        String template = "Header: {{title}}\nCode:\n```bash\n{{code_block}}\n```\nNotes: {{notes}}";
        Map<String, String> vars = Map.of(
                "title", "Fix regex $1 \\group & UTF-8: caf\u00E9 \u65E5\u672C\u8A9E \u2713",
                "code_block", "echo $HOME \"$1\" \\\\server\\share\\file\nprintf '%s\\n' '{{not_re_evaluated}}'",
                "notes", "Line 1\nLine 2\n  Indented line 3"
        );

        String rendered = engine.renderTemplate(template, vars);

        assertThat(rendered)
                .contains("Fix regex $1 \\group & UTF-8: caf\u00E9 \u65E5\u672C\u8A9E \u2713")
                .contains("echo $HOME \"$1\" \\\\server\\share\\file")
                .contains("printf '%s\\n' '{{not_re_evaluated}}'")
                .contains("Line 1\nLine 2\n  Indented line 3");
    }

    @Test
    void failsFastWhenRequiredVariablesAreMissingOrNullOrPlaceholderSyntaxInvalid() {
        Path repoRoot = locateRepoRoot();
        Map<String, String> incomplete = new HashMap<>(fullStandardVariables());
        incomplete.remove("verification_commands");
        incomplete.put("active_rules", null);

        assertThatThrownBy(() -> engine.render(repoRoot, incomplete))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("active_rules")
                .hasMessageContaining("verification_commands");

        assertThatThrownBy(() -> engine.renderTemplate("Hello {{ }} world", Map.of()))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid placeholder");

        assertThatThrownBy(() -> engine.renderTemplate("Hello {{foo + bar}}", Map.of()))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid placeholder");

        assertThatThrownBy(() -> engine.renderTemplate("   ", Map.of()))
                .isInstanceOf(ConfigurationException.class);
    }

    private static Map<String, String> fullStandardVariables() {
        Map<String, String> vars = new HashMap<>();
        vars.put("run_id", "run-051");
        vars.put("task_id", "TASK-051");
        vars.put("attempt_number", "1");
        vars.put("max_attempts", "3");
        vars.put("workspace_root", "D:/learning/flowpilot");
        vars.put("task_objective", "Implement PromptTemplateEngine cleanly");
        vars.put("task_scope", "Template interpolation and validation");
        vars.put("task_instructions", "1. Load template via DocumentManager.\n2. Replace variables safely.");
        vars.put("task_technical_requirements", "- Support all standard placeholders");
        vars.put("task_constraints", "- Pure string interpolation without expression evaluation");
        vars.put("active_rules", "- Follow coding standards");
        vars.put("prior_context_and_failures", "No previous failures (initial attempt).");
        vars.put("expected_files", "- flowpilot-prompt/src/main/java/dev/flowpilot/prompt/template/PromptTemplateEngine.java");
        vars.put("verification_commands", "- `mvn -pl flowpilot-prompt -am test`");
        return vars;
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
