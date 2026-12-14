package dev.flowpilot.persistence.state;

import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository.AttemptRecord;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Coordinates atomic run-level lease protection and deterministic idempotent execution-attempt
 * registration against SQLite repositories (DOC-205, DOC-301, TASK-024).
 */
public class LeaseAndIdempotencyService {

    private final TransactionManager transactionManager;
    private final RunRepository runRepository;
    private final TaskExecutionRepository taskExecutionRepository;
    private final Clock clock;

    /**
     * Creates a service sharing {@code transactionManager} with the supplied repositories using UTC clock.
     *
     * @param transactionManager      shared SQLite transaction coordinator
     * @param runRepository           run lease persistence port
     * @param taskExecutionRepository attempt persistence port enforcing unique idempotency keys
     */
    public LeaseAndIdempotencyService(
            TransactionManager transactionManager,
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository
    ) {
        this(transactionManager, runRepository, taskExecutionRepository, Clock.systemUTC());
    }

    /**
     * Full dependency-injection constructor allowing deterministic {@link Clock} injection.
     *
     * @param transactionManager      shared SQLite transaction coordinator
     * @param runRepository           run lease persistence port
     * @param taskExecutionRepository attempt persistence port enforcing unique idempotency keys
     * @param clock                   UTC clock used for lease expiry and attempt start timestamps
     */
    public LeaseAndIdempotencyService(
            TransactionManager transactionManager,
            RunRepository runRepository,
            TaskExecutionRepository taskExecutionRepository,
            Clock clock
    ) {
        this.transactionManager = Objects.requireNonNull(transactionManager, "transactionManager must not be null");
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository must not be null");
        this.taskExecutionRepository = Objects.requireNonNull(
                taskExecutionRepository, "taskExecutionRepository must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    /**
     * Attempts to atomically acquire or renew an active lease on {@code runId} for {@code ownerId}.
     * Reclaims expired leases automatically, prevents conflicting active leases across distinct owners,
     * and throws {@link FlowpilotException} if the run does not exist.
     *
     * @param runId   target workflow run identifier
     * @param ownerId non-blank process or worker identifier claiming the lease
     * @param ttl     positive lease time-to-live duration
     * @return {@code true} if the lease was acquired or renewed; {@code false} if held by another active owner
     */
    public boolean acquireLease(RunId runId, String ownerId, Duration ttl) {
        return acquireLease(runId, ownerId, ttl, false);
    }

    /**
     * Attempts to atomically acquire or recover a run lease, supporting {@code --force-claim}
     * recovery for stale leases missing expiration metadata as well as expired leases, while
     * never stealing an unexpired lease held by another owner.
     *
     * @param runId      target workflow run identifier
     * @param ownerId    non-blank process or worker identifier claiming the lease
     * @param ttl        positive lease time-to-live duration
     * @param forceClaim whether stale leases without expiry metadata may also be recovered
     * @return {@code true} if acquired or renewed; {@code false} if protected by an active or stale lease
     */
    public boolean acquireLease(RunId runId, String ownerId, Duration ttl, boolean forceClaim) {
        Objects.requireNonNull(runId, "runId must not be null");
        requireNonBlank(ownerId, "ownerId");
        Objects.requireNonNull(ttl, "ttl must not be null");
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive: " + ttl);
        }

        Instant now = clock.instant();
        Instant expiresAt = now.plus(ttl);

        // Execute the write-first conditional UPDATE directly via the repository so concurrent
        // threads never hit SQLite DEFERRED read-snapshot upgrade conflicts, while enforcing
        // active-lease protection atomically at the SQL level.
        boolean acquired = runRepository.tryAcquireLease(runId, ownerId, now, expiresAt, forceClaim);
        if (acquired) {
            return true;
        }

        Optional<RunRepository.RunRecord> existing = runRepository.findById(runId);
        if (existing.isEmpty()) {
            throw new FlowpilotException("RUN_NOT_FOUND", "Workflow run not found: " + runId.value());
        }
        return false;
    }

    /**
     * Releases the run lease only if {@code ownerId} is currently recorded as the lease owner.
     * Releasing another owner's lease or an already released lease is a safe, atomic no-op.
     *
     * @param runId   target workflow run identifier
     * @param ownerId non-blank lease owner identifier
     */
    public void releaseLease(RunId runId, String ownerId) {
        Objects.requireNonNull(runId, "runId must not be null");
        requireNonBlank(ownerId, "ownerId");
        runRepository.releaseLease(runId, ownerId);
    }

    /**
     * Atomically registers an execution attempt prior to dispatching work to an {@code AgentAdapter},
     * enforcing uniqueness via SQLite's {@code UNIQUE} constraint on {@code idempotency_key}.
     *
     * @param runId         workflow run identifier
     * @param taskId        task identifier
     * @param attemptNumber 1-based attempt number ({@code >= 1})
     * @param adapterId     selected adapter identifier
     * @param promptHash    SHA-256 digest of the rendered prompt
     * @return persisted {@link AttemptRecord}
     * @throws DuplicateSubmissionException if an attempt for {@code runId:taskId:attemptNumber} already exists
     */
    public AttemptRecord registerAttemptIdempotently(
            RunId runId,
            TaskId taskId,
            int attemptNumber,
            String adapterId,
            String promptHash
    ) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        if (attemptNumber <= 0) {
            throw new IllegalArgumentException("attemptNumber must be positive: " + attemptNumber);
        }
        requireNonBlank(adapterId, "adapterId");
        requireNonBlank(promptHash, "promptHash");

        String idempotencyKey = buildIdempotencyKey(runId, taskId, attemptNumber);
        AttemptRecord attempt = new AttemptRecord(
                "att-" + UUID.randomUUID(),
                runId,
                taskId,
                attemptNumber,
                idempotencyKey,
                adapterId,
                promptHash,
                Optional.empty(),
                Optional.empty(),
                0,
                clock.instant(),
                Optional.empty());

        return transactionManager.inTransaction(ignored -> {
            taskExecutionRepository.registerAttempt(attempt);
            return attempt;
        });
    }

    /**
     * Builds the canonical deterministic idempotency key {@code <runId>:<taskId>:<attemptNumber>}.
     *
     * @param runId         workflow run identifier
     * @param taskId        task identifier
     * @param attemptNumber 1-based attempt number ({@code >= 1})
     * @return deterministic idempotency key string
     */
    public static String buildIdempotencyKey(RunId runId, TaskId taskId, int attemptNumber) {
        Objects.requireNonNull(runId, "runId must not be null");
        Objects.requireNonNull(taskId, "taskId must not be null");
        if (attemptNumber <= 0) {
            throw new IllegalArgumentException("attemptNumber must be positive: " + attemptNumber);
        }
        return runId.value() + ":" + taskId.value() + ":" + attemptNumber;
    }

    private static void requireNonBlank(String value, String fieldName) {
        Objects.requireNonNull(value, fieldName + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
    }
}
