package dev.flowpilot.prompt;

import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.prompt.context.PromptContextRequest;
import dev.flowpilot.workspace.project.ProjectConfig;

/**
 * Facade contract for rendering deterministic, secret-redacted, token-budgeted {@link RenderedPrompt}
 * payloads (DOC-202, DOC-501, TASK-053).
 */
public interface PromptEngine {

    /**
     * Loads active prompt template via {@link ProjectConfig}, assembles context, trims to
     * {@code config.defaults().maxPromptTokens()}, normalizes line endings to LF, redacts secrets,
     * and hashes the result into a {@link RenderedPrompt}.
     *
     * @param config  validated project configuration
     * @param request prompt assembly inputs
     * @return immutable {@link RenderedPrompt}
     */
    RenderedPrompt render(ProjectConfig config, PromptContextRequest request);

    /**
     * Renders against an explicit template string and custom token budget.
     *
     * @param templateContent raw prompt template Markdown
     * @param request         prompt assembly inputs
     * @param maxPromptTokens positive token budget
     * @return immutable {@link RenderedPrompt}
     */
    RenderedPrompt renderWithTemplate(String templateContent, PromptContextRequest request, int maxPromptTokens);
}
