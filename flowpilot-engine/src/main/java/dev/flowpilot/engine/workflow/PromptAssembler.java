package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.RenderedPrompt;
import dev.flowpilot.domain.model.TaskDefinition;

/**
 * Port interface used by {@link WorkflowEngine} to assemble prompts without depending directly on
 * downstream prompt engine implementations (DOC-202, TASK-042).
 */
@FunctionalInterface
public interface PromptAssembler {

    RenderedPrompt assemble(TaskDefinition task, PromptAssemblyContext context);
}
