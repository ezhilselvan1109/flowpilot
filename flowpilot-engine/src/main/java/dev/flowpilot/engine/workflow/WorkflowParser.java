package dev.flowpilot.engine.workflow;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.workspace.project.ProjectConfig;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stateless parser for FLOWPILOT workflow YAML documents (DOC-310, TASK-041).
 *
 * <p>Uses strict Jackson YAML deserialization with snake_case naming, duplicate-key rejection,
 * unknown-property rejection, and UTF-8 encoding.
 */
public class WorkflowParser {

    private static final Logger log = LoggerFactory.getLogger(WorkflowParser.class);

    private final ObjectMapper yamlMapper;

    /**
     * Creates a {@code WorkflowParser} with strict Jackson YAML validation rules.
     */
    public WorkflowParser() {
        this.yamlMapper = new ObjectMapper(new YAMLFactory())
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
    }

    /**
     * Parses the default workflow configured in {@code config.defaults().workflow()}.
     *
     * @param config validated project configuration
     * @return immutable {@link WorkflowDefinition}
     */
    public WorkflowDefinition parse(ProjectConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        return parse(config, config.defaults().workflow());
    }

    /**
     * Parses a workflow YAML file referenced relative to {@code config.workspaceRoot()}.
     *
     * @param config               validated project configuration
     * @param relativeWorkflowPath workspace-relative workflow YAML path
     * @return immutable {@link WorkflowDefinition}
     */
    public WorkflowDefinition parse(ProjectConfig config, String relativeWorkflowPath) {
        Objects.requireNonNull(config, "config must not be null");
        Path resolved = config.resolveFilePath(relativeWorkflowPath);
        return parse(config.workspaceRoot(), resolved);
    }

    /**
     * Parses a workflow YAML file after verifying containment inside {@code workspaceRoot}.
     *
     * @param workspaceRoot canonical project workspace root
     * @param workflowFile  workflow YAML file path
     * @return immutable {@link WorkflowDefinition}
     */
    public WorkflowDefinition parse(Path workspaceRoot, Path workflowFile) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        Objects.requireNonNull(workflowFile, "workflowFile must not be null");
        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        Path candidate = workflowFile.isAbsolute()
                ? workflowFile.normalize()
                : normalizedRoot.resolve(workflowFile).normalize();

        if (!Files.exists(normalizedRoot, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(normalizedRoot)) {
            throw new ConfigurationException("Workspace root directory does not exist: " + normalizedRoot);
        }
        if (Files.isSymbolicLink(candidate) && !Files.exists(candidate)) {
            throw new ConfigurationException("Workflow file is a dangling symlink: " + candidate);
        }
        if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            throw new ConfigurationException("Workflow file not found: " + candidate);
        }
        try {
            Path realRoot = normalizedRoot.toRealPath();
            Path realFile = candidate.toRealPath();
            if (!realFile.startsWith(realRoot) || realFile.equals(realRoot)) {
                throw new ConfigurationException("Workflow file escapes workspace root: " + candidate);
            }
            if (!Files.isRegularFile(realFile)) {
                throw new ConfigurationException("Workflow path is not a regular file: " + candidate);
            }
            return readAndParse(realFile);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to verify or read workflow file: " + candidate, ex);
        }
    }

    /**
     * Parses a workflow YAML file from an explicit filesystem path.
     *
     * @param workflowFile workflow YAML path
     * @return immutable {@link WorkflowDefinition}
     */
    public WorkflowDefinition parse(Path workflowFile) {
        Objects.requireNonNull(workflowFile, "workflowFile must not be null");
        Path normalized = workflowFile.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized) && !Files.exists(normalized)) {
            throw new ConfigurationException("Workflow file is a dangling symlink: " + normalized);
        }
        if (!Files.exists(normalized) || !Files.isRegularFile(normalized)) {
            throw new ConfigurationException("Workflow file not found or not a regular file: " + normalized);
        }
        return readAndParse(normalized);
    }

    /**
     * Parses a workflow YAML string.
     *
     * @param yamlContent raw YAML content
     * @param sourceLabel descriptive source identifier for error reporting
     * @return immutable {@link WorkflowDefinition}
     */
    public WorkflowDefinition parseYaml(String yamlContent, String sourceLabel) {
        String source = (sourceLabel == null || sourceLabel.isBlank()) ? "<inline>" : sourceLabel;
        if (yamlContent == null || yamlContent.isBlank()) {
            throw new ConfigurationException("Workflow YAML content is empty: " + source);
        }
        try {
            YamlWorkflowDoc doc = yamlMapper.readValue(yamlContent, YamlWorkflowDoc.class);
            if (doc == null) {
                throw new ConfigurationException("Workflow YAML produced no root document: " + source);
            }
            WorkflowDefinition definition = doc.toWorkflowDefinition();
            log.debug("Parsed workflow '{}' from {}", definition.workflowId(), source);
            return definition;
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (JacksonException ex) {
            throw new ConfigurationException(
                    "Invalid workflow YAML in " + source + ": " + ex.getOriginalMessage(), ex);
        }
    }

    private WorkflowDefinition readAndParse(Path file) {
        try {
            String content = Files.readString(file, StandardCharsets.UTF_8);
            return parseYaml(content, file.toString());
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to read workflow file: " + file, ex);
        }
    }

    private static <T> T requireSection(T value, String fieldName) {
        if (value == null) {
            throw new ConfigurationException("Missing required workflow section: " + fieldName);
        }
        return value;
    }

    private static <T> T requireValue(T value, String fieldName) {
        if (value == null) {
            throw new ConfigurationException("Missing required workflow field: " + fieldName);
        }
        return value;
    }

    private static boolean optionalBool(Boolean value, boolean defaultValue) {
        return value != null ? value : defaultValue;
    }

    private static final class YamlWorkflowDoc {
        public String workflowId;
        public String workflowName;
        public String version;
        public String description;
        public YamlExecutionStrategy executionStrategy;
        public YamlApprovalPolicy approvalPolicy;
        public YamlRetryPolicy retryPolicy;
        public YamlTimeoutPolicy timeoutPolicy;
        public YamlTaskDependencies taskDependencies;
        public YamlCompletionConditions completionConditions;
        public YamlFailureHandling failureHandling;

        WorkflowDefinition toWorkflowDefinition() {
            return new WorkflowDefinition(
                    requireValue(workflowId, "workflow_id"),
                    requireValue(workflowName, "workflow_name"),
                    Optional.ofNullable(version),
                    Optional.ofNullable(description),
                    requireSection(executionStrategy, "execution_strategy").toDomain(),
                    requireSection(approvalPolicy, "approval_policy").toDomain(),
                    requireSection(retryPolicy, "retry_policy").toDomain(),
                    requireSection(timeoutPolicy, "timeout_policy").toDomain(),
                    requireSection(taskDependencies, "task_dependencies").toDomain(),
                    requireSection(completionConditions, "completion_conditions").toDomain(),
                    requireSection(failureHandling, "failure_handling").toDomain()
            );
        }
    }

    private static final class YamlExecutionStrategy {
        public String type;
        public Integer maxParallelTasks;
        public Boolean stopOnFirstUnrecoveredFailure;
        public String deterministicOrdering;
        public Boolean overrideTaskExecutionMode;
        public ExecutionMode forcedMode;

        ExecutionStrategy toDomain() {
            return new ExecutionStrategy(
                    requireValue(type, "execution_strategy.type"),
                    requireValue(maxParallelTasks, "execution_strategy.max_parallel_tasks"),
                    optionalBool(stopOnFirstUnrecoveredFailure, true),
                    deterministicOrdering != null && !deterministicOrdering.isBlank()
                            ? deterministicOrdering
                            : "PHASE_ASC_THEN_TASK_ID_ASC",
                    optionalBool(overrideTaskExecutionMode, false),
                    Optional.ofNullable(forcedMode)
            );
        }
    }

    private static final class YamlApprovalPolicy {
        public ApprovalMode mode;
        public ExecutionMode defaultIfUnspecified;
        public Boolean requireApprovalForAllTasks;
        public Boolean showRenderedPromptPreview;
        public Boolean allowPromptEditing;
        public Boolean allowSkipAction;
        public Integer approvalTimeoutSeconds;
        public String autoApproveAuditTag;
        public Boolean haltOnSecurityDenylistMatch;
        public YamlAutoApproveWhen autoApproveWhen;
        public YamlRequireApprovalWhen requireApprovalWhen;

        ApprovalPolicy toDomain() {
            return new ApprovalPolicy(
                    requireValue(mode, "approval_policy.mode"),
                    Optional.ofNullable(defaultIfUnspecified),
                    optionalBool(requireApprovalForAllTasks, false),
                    optionalBool(showRenderedPromptPreview, true),
                    optionalBool(allowPromptEditing, false),
                    optionalBool(allowSkipAction, false),
                    approvalTimeoutSeconds != null ? approvalTimeoutSeconds : 0,
                    Optional.ofNullable(autoApproveAuditTag).map(String::trim).filter(s -> !s.isBlank()),
                    optionalBool(haltOnSecurityDenylistMatch, true),
                    Optional.ofNullable(autoApproveWhen).map(YamlAutoApproveWhen::toDomain),
                    Optional.ofNullable(requireApprovalWhen).map(YamlRequireApprovalWhen::toDomain)
            );
        }
    }

    private static final class YamlAutoApproveWhen {
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<ExecutionMode> executionModeIs;
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<Priority> priorityNotIn;

        ApprovalPolicy.AutoApproveCondition toDomain() {
            return new ApprovalPolicy.AutoApproveCondition(
                    executionModeIs != null ? executionModeIs : List.of(),
                    priorityNotIn != null ? priorityNotIn : List.of()
            );
        }
    }

    private static final class YamlRequireApprovalWhen {
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<ExecutionMode> executionModeIs;
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<Priority> priorityIn;
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<String> phaseIn;

        ApprovalPolicy.RequireApprovalCondition toDomain() {
            return new ApprovalPolicy.RequireApprovalCondition(
                    executionModeIs != null ? executionModeIs : List.of(),
                    priorityIn != null ? priorityIn : List.of(),
                    phaseIn != null ? phaseIn : List.of()
            );
        }
    }

    private static final class YamlRetryPolicy {
        public Integer maxRetries;
        public BackoffStrategy backoffStrategy;
        public Integer initialDelaySeconds;
        public Double backoffMultiplier;
        public Boolean injectVerificationErrors;
        public Boolean requireApprovalBeforeRetry;
        public List<String> nonRetryableErrors;

        RetryPolicy toDomain() {
            return new RetryPolicy(
                    requireValue(maxRetries, "retry_policy.max_retries"),
                    requireValue(backoffStrategy, "retry_policy.backoff_strategy"),
                    requireValue(initialDelaySeconds, "retry_policy.initial_delay_seconds"),
                    backoffMultiplier != null ? backoffMultiplier : 2.0,
                    optionalBool(injectVerificationErrors, true),
                    optionalBool(requireApprovalBeforeRetry, false),
                    nonRetryableErrors != null ? nonRetryableErrors : List.of()
            );
        }
    }

    private static final class YamlTimeoutPolicy {
        public Integer defaultTaskTimeoutSeconds;
        public Integer verificationTimeoutSeconds;
        public Integer maxTotalRunSeconds;
        public Integer gracefulCancelSeconds;
        public TimeoutAction onTimeout;

        TimeoutPolicy toDomain() {
            return new TimeoutPolicy(
                    requireValue(defaultTaskTimeoutSeconds, "timeout_policy.default_task_timeout_seconds"),
                    requireValue(verificationTimeoutSeconds, "timeout_policy.verification_timeout_seconds"),
                    Optional.ofNullable(maxTotalRunSeconds),
                    gracefulCancelSeconds != null ? gracefulCancelSeconds : 0,
                    requireValue(onTimeout, "timeout_policy.on_timeout")
            );
        }
    }

    private static final class YamlTaskDependencies {
        public String sourceDir;
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<String> includePhases;
        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public List<String> includeTasks;
        public Boolean validateDagBeforeStart;
        public Boolean failOnCircularDependency;
        public Boolean failOnMissingDependency;

        TaskDependenciesPolicy toDomain() {
            return new TaskDependenciesPolicy(
                    requireValue(sourceDir, "task_dependencies.source_dir"),
                    includePhases != null ? includePhases : List.of(),
                    includeTasks != null ? includeTasks : List.of(),
                    optionalBool(validateDagBeforeStart, true),
                    optionalBool(failOnCircularDependency, true),
                    optionalBool(failOnMissingDependency, true)
            );
        }
    }

    private static final class YamlCompletionConditions {
        public Boolean requireAllTasksCompletedOrSkipped;
        public Boolean requireIndependentVerificationPass;
        public Boolean forbidDirectRunningToCompleted;
        public Boolean requireAuditApprovalRecord;

        CompletionConditions toDomain() {
            return new CompletionConditions(
                    optionalBool(requireAllTasksCompletedOrSkipped, true),
                    optionalBool(requireIndependentVerificationPass, true),
                    optionalBool(forbidDirectRunningToCompleted, true),
                    optionalBool(requireAuditApprovalRecord, true)
            );
        }
    }

    private static final class YamlFailureHandling {
        public String onApprovalRejected;
        public String onVerificationFailure;
        public String onRetriesExhausted;
        public String onAdapterUnavailable;
        public String onSecurityViolation;
        public Boolean preserveCheckpointOnFailure;

        FailureHandlingPolicy toDomain() {
            return new FailureHandlingPolicy(
                    Optional.ofNullable(onApprovalRejected),
                    Optional.ofNullable(onVerificationFailure),
                    Optional.ofNullable(onRetriesExhausted),
                    Optional.ofNullable(onAdapterUnavailable),
                    Optional.ofNullable(onSecurityViolation),
                    optionalBool(preserveCheckpointOnFailure, true)
            );
        }
    }
}
