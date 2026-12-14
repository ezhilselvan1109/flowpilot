package dev.flowpilot.prompt.template;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads prompt templates via {@link DocumentManager} and renders strict {@code {{var}}} placeholders
 * without evaluating expressions or corrupting {@code $}, backslash, or UTF-8 multiline content
 * (DOC-501, TASK-051).
 */
public class PromptTemplateEngine {

    public static final String DEFAULT_TEMPLATE_NAME = "prompt-template";

    /**
     * Canonical placeholder names required by {@code .flowpilot/templates/prompt-template.md}.
     */
    public static final Set<String> STANDARD_PLACEHOLDERS = Set.of(
            "run_id",
            "task_id",
            "attempt_number",
            "max_attempts",
            "workspace_root",
            "task_objective",
            "task_scope",
            "task_instructions",
            "task_technical_requirements",
            "task_constraints",
            "active_rules",
            "prior_context_and_failures",
            "expected_files",
            "verification_commands"
    );

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{([^}]*)\\}\\}");
    private static final Pattern VALID_VAR_NAME = Pattern.compile("^[A-Za-z0-9_.-]+$");

    private final DocumentManager documentManager;

    /**
     * Creates a {@code PromptTemplateEngine} backed by a default {@link DocumentManager}.
     */
    public PromptTemplateEngine() {
        this(new DocumentManager());
    }

    /**
     * Creates a {@code PromptTemplateEngine} loading templates through {@code documentManager}.
     *
     * @param documentManager workspace document loader
     */
    public PromptTemplateEngine(DocumentManager documentManager) {
        this.documentManager = Objects.requireNonNull(documentManager, "documentManager must not be null");
    }

    /**
     * Loads the default {@code prompt-template.md} through {@link DocumentManager}.
     *
     * @param workspaceRoot root directory of the FLOWPILOT workspace
     * @return raw template content
     */
    public String loadTemplate(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        return documentManager.loadTemplate(workspaceRoot, DEFAULT_TEMPLATE_NAME);
    }

    /**
     * Loads the default {@code prompt-template.md} using an already validated {@link ProjectConfig}.
     *
     * @param config validated project configuration
     * @return raw template content
     */
    public String loadTemplate(ProjectConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        return documentManager.loadTemplate(config, DEFAULT_TEMPLATE_NAME);
    }

    /**
     * Loads a named template using an already validated {@link ProjectConfig}.
     *
     * @param config       validated project configuration
     * @param templateName template filename or base name inside {@code templates_dir}
     * @return raw template content
     */
    public String loadTemplate(ProjectConfig config, String templateName) {
        Objects.requireNonNull(config, "config must not be null");
        if (templateName == null || templateName.isBlank()) {
            throw new ConfigurationException("templateName must not be null or blank");
        }
        return documentManager.loadTemplate(config, templateName);
    }

    /**
     * Loads the default prompt template from {@code workspaceRoot} and renders all placeholders.
     */
    public String render(Path workspaceRoot, Map<String, String> variables) {
        return renderTemplate(loadTemplate(workspaceRoot), variables);
    }

    /**
     * Loads the default prompt template from {@code config} and renders all placeholders.
     */
    public String render(ProjectConfig config, Map<String, String> variables) {
        return renderTemplate(loadTemplate(config), variables);
    }

    /**
     * Loads {@code templateName} via {@link DocumentManager} and renders all placeholders.
     */
    public String render(ProjectConfig config, String templateName, Map<String, String> variables) {
        return renderTemplate(loadTemplate(config, templateName), variables);
    }

    /**
     * Renders {@code templateContent} by replacing {@code {{var}}} placeholders in a single pass
     * using {@link Matcher#quoteReplacement(String)}.
     *
     * @param templateContent raw template Markdown
     * @param variables       variable lookup table
     * @return rendered Markdown string
     * @throws ConfigurationException if template syntax is invalid or any placeholder variable is missing/null
     */
    public String renderTemplate(String templateContent, Map<String, String> variables) {
        if (templateContent == null || templateContent.isBlank()) {
            throw new ConfigurationException("Prompt template content must not be null or blank");
        }
        if (variables == null) {
            throw new ConfigurationException("Template variables map must not be null");
        }

        Set<String> missing = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(templateContent);
        StringBuilder output = new StringBuilder(templateContent.length() + 256);

        while (matcher.find()) {
            String rawKey = matcher.group(1);
            String trimmedKey = rawKey == null ? "" : rawKey.trim();
            if (trimmedKey.isEmpty() || !VALID_VAR_NAME.matcher(trimmedKey).matches()) {
                throw new ConfigurationException(
                        "Invalid placeholder syntax in prompt template: '{{" + rawKey + "}}'");
            }
            if (!variables.containsKey(trimmedKey) || variables.get(trimmedKey) == null) {
                missing.add(trimmedKey);
                continue;
            }
            String replacement = variables.get(trimmedKey);
            matcher.appendReplacement(output, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(output);

        if (!missing.isEmpty()) {
            throw new ConfigurationException(
                    "Missing required prompt template variable(s): " + String.join(", ", missing));
        }

        return output.toString();
    }

    /**
     * Extracts all placeholder names referenced by {@code templateContent} in first-appearance order.
     */
    public Set<String> extractPlaceholders(String templateContent) {
        if (templateContent == null || templateContent.isBlank()) {
            throw new ConfigurationException("Prompt template content must not be null or blank");
        }
        Set<String> placeholders = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(templateContent);
        while (matcher.find()) {
            String rawKey = matcher.group(1);
            String trimmedKey = rawKey == null ? "" : rawKey.trim();
            if (trimmedKey.isEmpty() || !VALID_VAR_NAME.matcher(trimmedKey).matches()) {
                throw new ConfigurationException(
                        "Invalid placeholder syntax in prompt template: '{{" + rawKey + "}}'");
            }
            placeholders.add(trimmedKey);
        }
        return Set.copyOf(placeholders);
    }
}
