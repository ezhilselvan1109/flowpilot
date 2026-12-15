package dev.flowpilot.domain.spi;

import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.TaskDefinition;
import java.nio.file.Path;
import java.util.List;

/**
 * Service Provider Interface (SPI) for independent task verification checks evaluated by the
 * verification engine before any task can transition to {@code COMPLETED} (DOC-202, DOC-303).
 *
 * <p>Architectural note: {@code TASK-013} also refers to {@code CheckResult}, which is defined as an
 * immutable model record at {@link dev.flowpilot.domain.model.CheckResult} per {@code DOC-203};
 * this contract reuses that canonical model type directly instead of duplicating it.
 */
public interface Verifier {

    /**
     * Returns the identifier of this verifier component (e.g., {@code "file-exists"},
     * {@code "workspace-boundary"}, {@code "command"}).
     *
     * @return non-blank verifier identifier
     */
    String verifierName();

    /**
     * Runs independent verification checks for {@code task} inside {@code workspaceRoot}.
     *
     * @param task          task definition declaring expected files and verification commands
     * @param workspaceRoot canonical root path of the target project workspace
     * @return ordered list of {@link CheckResult} items (empty list if not applicable, never null)
     */
    List<CheckResult> verify(TaskDefinition task, Path workspaceRoot);
}
