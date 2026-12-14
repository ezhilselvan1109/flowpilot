package dev.flowpilot.prompt;

import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.prompt.budget.TokenBudgeter;
import dev.flowpilot.prompt.context.AssembledPromptContext;
import dev.flowpilot.prompt.context.PromptContextAssembler;
import dev.flowpilot.prompt.context.PromptContextRequest;
import dev.flowpilot.prompt.template.PromptTemplateEngine;
import dev.flowpilot.workspace.document.DocumentManager;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Objects;

/**
 * Default {@link PromptEngine} implementation combining {@link PromptContextAssembler},
 * {@link TokenBudgeter}, {@link PromptTemplateEngine}, {@link SecretRedactor}, and deterministic
 * UTF-8 SHA-256 hashing over LF-normalized text (DOC-501, TASK-053).
 */
public class DefaultPromptEngine implements PromptEngine {

    private static final HexFormat LOWER_HEX = HexFormat.of();

    private final PromptTemplateEngine templateEngine;
    private final PromptContextAssembler contextAssembler;
    private final TokenBudgeter tokenBudgeter;
    private final SecretRedactor secretRedactor;
    private final Clock clock;

    /**
     * Creates a {@code DefaultPromptEngine} with default collaborators and system UTC clock.
     */
    public DefaultPromptEngine() {
        this(new DocumentManager(), Clock.systemUTC());
    }

    /**
     * Creates a {@code DefaultPromptEngine} using the supplied {@link DocumentManager} and {@link Clock}.
     */
    public DefaultPromptEngine(DocumentManager documentManager, Clock clock) {
        this(
                new PromptTemplateEngine(documentManager),
                new PromptContextAssembler(),
                new TokenBudgeter(),
                new SecretRedactor(),
                clock
        );
    }

    /**
     * Creates a {@code DefaultPromptEngine} with all collaborators injected explicitly.
     */
    public DefaultPromptEngine(
            PromptTemplateEngine templateEngine,
            PromptContextAssembler contextAssembler,
            TokenBudgeter tokenBudgeter,
            SecretRedactor secretRedactor,
            Clock clock
    ) {
        this.templateEngine = Objects.requireNonNull(templateEngine, "templateEngine must not be null");
        this.contextAssembler = Objects.requireNonNull(contextAssembler, "contextAssembler must not be null");
        this.tokenBudgeter = Objects.requireNonNull(tokenBudgeter, "tokenBudgeter must not be null");
        this.secretRedactor = Objects.requireNonNull(secretRedactor, "secretRedactor must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public RenderedPrompt render(ProjectConfig config, PromptContextRequest request) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(request, "request must not be null");
        String template = templateEngine.loadTemplate(config);
        return renderWithTemplate(template, request, config.defaults().maxPromptTokens());
    }

    @Override
    public RenderedPrompt renderWithTemplate(
            String templateContent, PromptContextRequest request, int maxPromptTokens) {
        Objects.requireNonNull(templateContent, "templateContent must not be null");
        Objects.requireNonNull(request, "request must not be null");

        String normalizedTemplate = TokenBudgeter.normalizeLineEndings(templateContent);
        AssembledPromptContext assembled = contextAssembler.assemble(request);

        AssembledPromptContext budgeted = tokenBudgeter.fitWithinBudget(
                assembled,
                candidate -> renderAndNormalize(normalizedTemplate, candidate),
                maxPromptTokens);

        String finalContent = renderAndNormalize(normalizedTemplate, budgeted);
        int estimatedTokens = tokenBudgeter.estimateTokens(finalContent);
        String sha256 = computeSha256Hex(finalContent);
        String promptId = "prompt-" + request.task().id().value()
                + "-a" + request.attemptNumber()
                + "-" + sha256.substring(0, 12);

        return new RenderedPrompt(
                promptId,
                request.task().id(),
                request.attemptNumber(),
                finalContent,
                sha256,
                estimatedTokens,
                clock.instant()
        );
    }

    private String renderAndNormalize(String normalizedTemplate, AssembledPromptContext context) {
        String rawRendered = templateEngine.renderTemplate(normalizedTemplate, context.toTemplateVariables());
        String lfNormalized = TokenBudgeter.normalizeLineEndings(rawRendered);
        return secretRedactor.redact(lfNormalized);
    }

    /**
     * Computes deterministic 64-char lowercase hexadecimal SHA-256 digest of UTF-8 text.
     */
    public static String computeSha256Hex(String normalizedUtf8Text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalizedUtf8Text.getBytes(StandardCharsets.UTF_8));
            return LOWER_HEX.formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }
}
