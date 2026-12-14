package dev.flowpilot.prompt.context;

import dev.flowpilot.domain.model.TaskId;
import java.util.Objects;

/**
 * Concise summary of a completed upstream dependency task included in downstream prompt context (TASK-052).
 *
 * @param taskId  completed dependency identifier
 * @param title   dependency task title
 * @param summary short outcome or deliverable summary
 */
public record DependencySummary(TaskId taskId, String title, String summary) {

    public DependencySummary {
        Objects.requireNonNull(taskId, "taskId must not be null");
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("summary must not be blank");
        }
        title = title.trim();
        summary = summary.trim();
    }
}
