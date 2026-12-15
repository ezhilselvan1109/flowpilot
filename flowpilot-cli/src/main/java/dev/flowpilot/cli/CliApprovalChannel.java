package dev.flowpilot.cli;

import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.engine.workflow.ApprovalChannel;
import dev.flowpilot.engine.workflow.ApprovalDecision;
import dev.flowpilot.engine.workflow.ApprovalRequest;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;

/**
 * CLI {@link ApprovalChannel} supporting both interactive terminal prompts (including prompt editing)
 * and safe non-interactive deferral for CI pipelines via {@code --non-interactive} (TASK-082, ADR-012).
 */
public class CliApprovalChannel implements ApprovalChannel {

    private static final SecretRedactor SECRET_REDACTOR = new SecretRedactor();

    private final BufferedReader in;
    private final PrintWriter out;
    private final boolean nonInteractive;
    private final Clock clock;

    /**
     * Creates a {@code CliApprovalChannel} reading from standard input only when interactive mode is enabled.
     */
    public CliApprovalChannel(PrintWriter out, boolean nonInteractive, Clock clock) {
        this(
                nonInteractive
                        ? null
                        : new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)),
                out,
                nonInteractive,
                clock
        );
    }

    /**
     * Creates a {@code CliApprovalChannel} with explicit input reader and output writer for deterministic tests.
     */
    public CliApprovalChannel(BufferedReader in, PrintWriter out, boolean nonInteractive, Clock clock) {
        this.in = in;
        this.out = Objects.requireNonNull(out, "out must not be null");
        this.nonInteractive = nonInteractive;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public ApprovalDecision requestApproval(ApprovalRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        if (nonInteractive) {
            String message = "Approval required in non-interactive mode for task "
                    + request.task().id().value()
                    + "; run `flowpilot approve --run " + request.runId().value()
                    + " --task " + request.task().id().value() + "` then `flowpilot resume`.";
            out.println(message);
            out.flush();
            return ApprovalDecision.reject("cli-non-interactive", message, clock.instant());
        }

        if (in == null) {
            return ApprovalDecision.reject(
                    "cli-operator", "No stdin reader available for interactive approval", clock.instant());
        }

        out.println();
        out.printf("=== Approval Required: %s (%s) ===%n",
                request.task().id().value(), SECRET_REDACTOR.redact(request.task().title()));
        out.printf("Run: %s | Phase: %s | Priority: %s | Mode: %s%n",
                request.runId().value(),
                request.task().phase(),
                request.task().priority(),
                request.task().executionMode());
        out.printf("Reason: %s%n", SECRET_REDACTOR.redact(request.approvalReason()));

        if (request.showRenderedPromptPreview()) {
            out.println("--- Rendered Prompt Preview ---");
            out.println(SECRET_REDACTOR.redact(request.prompt().content()));
            out.println("-------------------------------");
        }

        String optionsPrompt = request.allowPromptEditing()
                ? "Approve execution? [y]es / [n]o / [e]dit: "
                : "Approve execution? [y]es / [n]o: ";
        out.print(optionsPrompt);
        out.flush();

        try {
            String line = in.readLine();
            if (line == null) {
                return ApprovalDecision.reject(
                        "cli-operator", "EOF encountered waiting for interactive CLI approval", clock.instant());
            }
            String normalized = line.trim().toLowerCase(Locale.ROOT);
            if ("y".equals(normalized) || "yes".equals(normalized)) {
                return ApprovalDecision.approve("cli-operator", "Approved interactively in CLI", clock.instant());
            }
            if (request.allowPromptEditing() && ("e".equals(normalized) || "edit".equals(normalized))) {
                out.println("Enter replacement prompt content (end with line `END_PROMPT`):");
                out.flush();
                StringBuilder replacement = new StringBuilder();
                String editLine;
                while ((editLine = in.readLine()) != null) {
                    if ("END_PROMPT".equals(editLine.trim())) {
                        break;
                    }
                    if (!replacement.isEmpty()) {
                        replacement.append('\n');
                    }
                    replacement.append(editLine);
                }
                String updatedPrompt = replacement.toString().trim();
                if (updatedPrompt.isEmpty()) {
                    return ApprovalDecision.reject(
                            "cli-operator", "Empty replacement prompt rejected", clock.instant());
                }
                return ApprovalDecision.modifyPrompt(
                        "cli-operator",
                        SECRET_REDACTOR.redact(updatedPrompt),
                        "Prompt modified interactively in CLI",
                        clock.instant());
            }
            return ApprovalDecision.reject(
                    "cli-operator", "Operator declined interactive approval: " + line.trim(), clock.instant());
        } catch (IOException ex) {
            return ApprovalDecision.reject(
                    "cli-operator", "Failed reading interactive approval input: " + ex.getMessage(), clock.instant());
        }
    }
}
