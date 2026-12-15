package dev.flowpilot.domain.exception;

import dev.flowpilot.domain.model.TaskStatus;
import java.util.Objects;

/**
 * Thrown when an operation attempts a disallowed {@link TaskStatus} lifecycle transition
 * according to DOC-302 (TASK-023).
 */
public class IllegalStateTransitionException extends FlowpilotException {

    private static final String ERROR_CODE = "ILLEGAL_STATE_TRANSITION";
    private final TaskStatus fromStatus;
    private final TaskStatus toStatus;

    public IllegalStateTransitionException(TaskStatus fromStatus, TaskStatus toStatus, String reason) {
        super(ERROR_CODE, buildMessage(fromStatus, toStatus, reason));
        this.fromStatus = Objects.requireNonNull(fromStatus, "fromStatus must not be null");
        this.toStatus = Objects.requireNonNull(toStatus, "toStatus must not be null");
    }

    public TaskStatus getFromStatus() {
        return fromStatus;
    }

    public TaskStatus getToStatus() {
        return toStatus;
    }

    private static String buildMessage(TaskStatus fromStatus, TaskStatus toStatus, String reason) {
        Objects.requireNonNull(fromStatus, "fromStatus must not be null");
        Objects.requireNonNull(toStatus, "toStatus must not be null");
        String detail = (reason == null || reason.isBlank()) ? "transition not permitted" : reason;
        return "Illegal transition from " + fromStatus + " to " + toStatus + ": " + detail;
    }
}
