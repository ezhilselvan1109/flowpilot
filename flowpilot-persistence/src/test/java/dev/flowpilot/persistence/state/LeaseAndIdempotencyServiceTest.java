package dev.flowpilot.persistence.state;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.DuplicateSubmissionException;
import dev.flowpilot.domain.exception.FlowpilotException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.RunId;
import dev.flowpilot.domain.model.TaskId;
import dev.flowpilot.domain.model.TaskStatus;
import dev.flowpilot.domain.spi.RunRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository;
import dev.flowpilot.domain.spi.TaskExecutionRepository.AttemptRecord;
import dev.flowpilot.persistence.sqlite.MigrationRunner;
import dev.flowpilot.persistence.sqlite.SqliteConnectionManager;
import dev.flowpilot.persistence.sqlite.SqliteRunRepository;
import dev.flowpilot.persistence.sqlite.SqliteTaskExecutionRepository;
import dev.flowpilot.persistence.sqlite.TransactionManager;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LeaseAndIdempotencyServiceTest {

    private static final Instant T0 = Instant.parse("2026-12-14T10:30:00Z");

    @Test
    void leaseLifecycleShouldEnforceOwnershipRenewalExpiryForceClaimAndInputValidation(
            @TempDir Path tempDir) {
        MutableClock clock = new MutableClock(T0);
        Fixture fixture = createFixture(tempDir, clock);
        RunId runId = new RunId("run-lease-01");
        seedRun(fixture, runId, new TaskId("TASK-024"), T0);

        Duration ttl = Duration.ofSeconds(60);

        // 1. First owner acquires lease; 2. second owner is rejected while active
        assertThat(fixture.service.acquireLease(runId, "owner-1", ttl)).isTrue();
        assertThat(fixture.service.acquireLease(runId, "owner-2", ttl)).isFalse();
        assertThat(fixture.runs.findById(runId)).get()
                .extracting(RunRepository.RunRecord::leaseOwner)
                .isEqualTo(Optional.of("owner-1"));

        // 3. Same owner renews active lease and extends expiry
        clock.advance(Duration.ofSeconds(20));
        assertThat(fixture.service.acquireLease(runId, "owner-1", ttl)).isTrue();
        assertThat(fixture.runs.findById(runId)).get()
                .extracting(RunRepository.RunRecord::leaseExpiresAt)
                .isEqualTo(Optional.of(T0.plusSeconds(80)));

        // 6. Force claim MUST NOT steal an unexpired lease from another active owner
        assertThat(fixture.service.acquireLease(runId, "owner-2", ttl, true)).isFalse();
        assertThat(fixture.runs.findById(runId)).get()
                .satisfies(active -> {
                    assertThat(active.leaseOwner()).isEqualTo(Optional.of("owner-1"));
                    assertThat(active.leaseExpiresAt()).isEqualTo(Optional.of(T0.plusSeconds(80)));
                });

        // 4. Expired lease can be reclaimed cleanly
        clock.advance(Duration.ofSeconds(61));
        Instant expectedOwner2Expiry = clock.instant().plus(ttl);
        assertThat(fixture.service.acquireLease(runId, "owner-2", ttl)).isTrue();
        assertThat(fixture.runs.findById(runId)).get()
                .satisfies(reclaimed -> {
                    assertThat(reclaimed.leaseOwner()).isEqualTo(Optional.of("owner-2"));
                    assertThat(reclaimed.leaseExpiresAt()).isEqualTo(Optional.of(expectedOwner2Expiry));
                });

        // 7. Wrong owner cannot release lease; 8. current owner release + repeated release are deterministic
        fixture.service.releaseLease(runId, "owner-1");
        assertThat(fixture.runs.findById(runId)).get()
                .extracting(RunRepository.RunRecord::leaseOwner)
                .isEqualTo(Optional.of("owner-2"));

        fixture.service.releaseLease(runId, "owner-2");
        assertThat(fixture.runs.findById(runId)).get()
                .satisfies(released -> {
                    assertThat(released.leaseOwner()).isEmpty();
                    assertThat(released.leaseExpiresAt()).isEmpty();
                });
        assertThatCode(() -> fixture.service.releaseLease(runId, "owner-2")).doesNotThrowAnyException();

        // 5. NULL-expiry stale lease: rejected by normal acquisition, recovered cleanly by forceClaim=true
        RunId staleRunId = new RunId("run-stale-01");
        fixture.runs.save(new RunRepository.RunRecord(
                staleRunId, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.empty(), Optional.of("crashed-pid"), Optional.empty(),
                T0, T0, Optional.empty()));
        assertThat(fixture.service.acquireLease(staleRunId, "rescuer-pid", ttl, false)).isFalse();
        assertThat(fixture.runs.findById(staleRunId)).get()
                .satisfies(stillStale -> {
                    assertThat(stillStale.leaseOwner()).isEqualTo(Optional.of("crashed-pid"));
                    assertThat(stillStale.leaseExpiresAt()).isEmpty();
                });

        Instant expectedRecoveredExpiry = clock.instant().plus(ttl);
        assertThat(fixture.service.acquireLease(staleRunId, "rescuer-pid", ttl, true)).isTrue();
        assertThat(fixture.runs.findById(staleRunId)).get()
                .satisfies(recovered -> {
                    assertThat(recovered.leaseOwner()).isEqualTo(Optional.of("rescuer-pid"));
                    assertThat(recovered.leaseExpiresAt()).isEqualTo(Optional.of(expectedRecoveredExpiry));
                });

        // 9-11. Input validation and missing run ID handling
        assertThatThrownBy(() -> fixture.service.acquireLease(runId, "owner", Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.service.acquireLease(runId, "owner", Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.service.acquireLease(runId, "  ", ttl))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.service.acquireLease(runId, null, ttl))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> fixture.service.releaseLease(runId, " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.service.acquireLease(new RunId("missing-run"), "owner", ttl))
                .isInstanceOf(FlowpilotException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void attemptRegistrationShouldEnforceDeterministicIdempotencyAndValidation(@TempDir Path tempDir) {
        MutableClock clock = new MutableClock(T0);
        Fixture fixture = createFixture(tempDir, clock);

        RunId run1 = new RunId("run-idem-1");
        RunId run2 = new RunId("run-idem-2");
        TaskId task1 = new TaskId("TASK-023");
        TaskId task2 = new TaskId("TASK-024");

        seedRun(fixture, run1, task1, T0);
        fixture.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                run1, task2, "PHASE-02", TaskStatus.READY, 0, 2, Optional.empty(), T0));
        seedRun(fixture, run2, task1, T0);

        assertThat(LeaseAndIdempotencyService.buildIdempotencyKey(run1, task1, 1))
                .isEqualTo("run-idem-1:TASK-023:1");

        AttemptRecord first = fixture.service.registerAttemptIdempotently(
                run1, task1, 1, "mock", "sha256-hash-1");
        assertThat(first.attemptId()).startsWith("att-");
        assertThat(first.idempotencyKey()).isEqualTo("run-idem-1:TASK-023:1");
        assertThat(first.startedAt()).isEqualTo(T0);

        // Duplicate registration throws DuplicateSubmissionException and creates no extra row
        assertThatThrownBy(() -> fixture.service.registerAttemptIdempotently(
                run1, task1, 1, "mock", "sha256-hash-1"))
                .isInstanceOf(DuplicateSubmissionException.class);
        assertThat(fixture.tasks.findAttempts(run1, task1)).hasSize(1);

        // Independent dimensions succeed: different attempt number, different task, different run
        AttemptRecord attempt2 = fixture.service.registerAttemptIdempotently(
                run1, task1, 2, "mock", "sha256-hash-2");
        AttemptRecord otherTask = fixture.service.registerAttemptIdempotently(
                run1, task2, 1, "mock", "sha256-hash-3");
        AttemptRecord otherRun = fixture.service.registerAttemptIdempotently(
                run2, task1, 1, "mock", "sha256-hash-4");

        assertThat(attempt2.idempotencyKey()).isEqualTo("run-idem-1:TASK-023:2");
        assertThat(otherTask.idempotencyKey()).isEqualTo("run-idem-1:TASK-024:1");
        assertThat(otherRun.idempotencyKey()).isEqualTo("run-idem-2:TASK-023:1");
        assertThat(fixture.tasks.findAttempts(run1, task1)).hasSize(2);

        // Invalid argument rejection
        assertThatThrownBy(() -> fixture.service.registerAttemptIdempotently(run1, task1, 0, "mock", "h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.service.registerAttemptIdempotently(run1, task1, -2, "mock", "h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.service.registerAttemptIdempotently(run1, task1, 3, " ", "h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> fixture.service.registerAttemptIdempotently(run1, task1, 3, "mock", "  "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void concurrentLeaseAcquisitionRaceShouldGrantExactlyOneOwnerAcrossThreads(@TempDir Path tempDir)
            throws Exception {
        Fixture fixture = createFixture(tempDir, Clock.fixed(T0, ZoneOffset.UTC));
        int rounds = 5;

        for (int round = 0; round < rounds; round++) {
            RunId runId = new RunId("run-race-" + round);
            seedRun(fixture, runId, new TaskId("TASK-024"), T0);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> futures = new ArrayList<>();

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                for (int t = 0; t < 2; t++) {
                    String owner = "worker-" + t;
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        start.await();
                        return fixture.service.acquireLease(runId, owner, Duration.ofMinutes(5));
                    }));
                }

                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                List<Boolean> outcomes = new ArrayList<>();
                for (Future<Boolean> future : futures) {
                    outcomes.add(future.get(10, TimeUnit.SECONDS));
                }

                assertThat(outcomes).containsExactlyInAnyOrder(true, false);
                assertThat(fixture.runs.findById(runId)).get()
                        .satisfies(record -> {
                            assertThat(record.leaseOwner().orElseThrow()).isIn("worker-0", "worker-1");
                            assertThat(record.leaseExpiresAt()).contains(T0.plus(Duration.ofMinutes(5)));
                        });
            } finally {
                executor.shutdownNow();
                assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    @Test
    void concurrentForceClaimShouldProtectActiveLeasesAndAllowSingleWinnerForStaleLease(
            @TempDir Path tempDir) throws Exception {
        Fixture fixture = createFixture(tempDir, Clock.fixed(T0, ZoneOffset.UTC));
        Duration ttl = Duration.ofMinutes(5);

        // Part A: Active unexpired lease held by active-owner cannot be stolen by concurrent force-claims
        RunId activeRun = new RunId("run-fc-active");
        seedRun(fixture, activeRun, new TaskId("TASK-024"), T0);
        assertThat(fixture.service.acquireLease(activeRun, "active-owner", ttl)).isTrue();

        CountDownLatch readyActive = new CountDownLatch(2);
        CountDownLatch startActive = new CountDownLatch(1);
        ExecutorService activeExecutor = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> futures = List.of(
                    activeExecutor.submit(() -> {
                        readyActive.countDown();
                        startActive.await();
                        return fixture.service.acquireLease(activeRun, "stealer-1", ttl, true);
                    }),
                    activeExecutor.submit(() -> {
                        readyActive.countDown();
                        startActive.await();
                        return fixture.service.acquireLease(activeRun, "stealer-2", ttl, true);
                    }));
            assertThat(readyActive.await(5, TimeUnit.SECONDS)).isTrue();
            startActive.countDown();
            for (Future<Boolean> future : futures) {
                assertThat(future.get(10, TimeUnit.SECONDS)).isFalse();
            }
        } finally {
            activeExecutor.shutdownNow();
            assertThat(activeExecutor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(fixture.runs.findById(activeRun)).get()
                .satisfies(record -> {
                    assertThat(record.leaseOwner()).isEqualTo(Optional.of("active-owner"));
                    assertThat(record.leaseExpiresAt()).isEqualTo(Optional.of(T0.plus(ttl)));
                });

        // Part B: Stale NULL-expiry lease recovers under concurrent force-claims with exactly one winner
        RunId staleRun = new RunId("run-fc-stale");
        fixture.runs.save(new RunRepository.RunRecord(
                staleRun, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.empty(), Optional.of("crashed-pid"), Optional.empty(), T0, T0, Optional.empty()));

        CountDownLatch readyStale = new CountDownLatch(2);
        CountDownLatch startStale = new CountDownLatch(1);
        ExecutorService staleExecutor = Executors.newFixedThreadPool(2);
        try {
            List<Future<Boolean>> futures = List.of(
                    staleExecutor.submit(() -> {
                        readyStale.countDown();
                        startStale.await();
                        return fixture.service.acquireLease(staleRun, "rescuer-1", ttl, true);
                    }),
                    staleExecutor.submit(() -> {
                        readyStale.countDown();
                        startStale.await();
                        return fixture.service.acquireLease(staleRun, "rescuer-2", ttl, true);
                    }));
            assertThat(readyStale.await(5, TimeUnit.SECONDS)).isTrue();
            startStale.countDown();
            List<Boolean> outcomes = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                outcomes.add(future.get(10, TimeUnit.SECONDS));
            }
            assertThat(outcomes).containsExactlyInAnyOrder(true, false);
        } finally {
            staleExecutor.shutdownNow();
            assertThat(staleExecutor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(fixture.runs.findById(staleRun)).get()
                .satisfies(record -> {
                    assertThat(record.leaseOwner().orElseThrow()).isIn("rescuer-1", "rescuer-2");
                    assertThat(record.leaseExpiresAt()).isEqualTo(Optional.of(T0.plus(ttl)));
                });
    }

    @Test
    void concurrentAttemptRegistrationRaceShouldAllowOneSuccessAndThrowDuplicateToCompetitor(
            @TempDir Path tempDir) throws Exception {
        Fixture fixture = createFixture(tempDir, Clock.fixed(T0, ZoneOffset.UTC));
        int rounds = 5;

        for (int round = 0; round < rounds; round++) {
            RunId runId = new RunId("run-att-race-" + round);
            TaskId taskId = new TaskId("TASK-024");
            seedRun(fixture, runId, taskId, T0);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Optional<AttemptRecord>>> futures = new ArrayList<>();
            List<Throwable> failures = new ArrayList<>();

            ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                for (int t = 0; t < 2; t++) {
                    String adapter = "adapter-" + t;
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        start.await();
                        try {
                            return Optional.of(fixture.service.registerAttemptIdempotently(
                                    runId, taskId, 1, adapter, "sha256-prompt"));
                        } catch (DuplicateSubmissionException duplicate) {
                            failures.add(duplicate);
                            return Optional.empty();
                        }
                    }));
                }

                assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                List<AttemptRecord> successes = new ArrayList<>();
                for (Future<Optional<AttemptRecord>> future : futures) {
                    future.get(10, TimeUnit.SECONDS).ifPresent(successes::add);
                }

                assertThat(successes).hasSize(1);
                assertThat(failures)
                        .singleElement()
                        .isInstanceOf(DuplicateSubmissionException.class);
                assertThat(fixture.tasks.findAttempts(runId, taskId))
                        .singleElement()
                        .satisfies(row -> assertThat(row.attemptId()).isEqualTo(successes.get(0).attemptId()));
            } finally {
                executor.shutdownNow();
                assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    private static void seedRun(Fixture fixture, RunId runId, TaskId taskId, Instant now) {
        fixture.runs.save(new RunRepository.RunRecord(
                runId, "flowpilot", "sequential", ExecutionMode.AUTOMATIC, "RUNNING",
                Optional.of(taskId), Optional.empty(), Optional.empty(), now, now, Optional.empty()));
        fixture.tasks.saveTaskExecution(new TaskExecutionRepository.TaskRecord(
                runId, taskId, "PHASE-02", TaskStatus.READY, 0, 2, Optional.empty(), now));
    }

    private static Fixture createFixture(Path tempDir, Clock clock) {
        SqliteConnectionManager connectionManager = SqliteConnectionManager.forWorkspace(tempDir);
        new MigrationRunner(connectionManager).migrate();
        TransactionManager tx = new TransactionManager(connectionManager);
        SqliteRunRepository runs = new SqliteRunRepository(tx);
        SqliteTaskExecutionRepository tasks = new SqliteTaskExecutionRepository(tx);
        LeaseAndIdempotencyService service = new LeaseAndIdempotencyService(tx, runs, tasks, clock);
        return new Fixture(tx, runs, tasks, service);
    }

    private record Fixture(
            TransactionManager tx,
            RunRepository runs,
            TaskExecutionRepository tasks,
            LeaseAndIdempotencyService service
    ) {
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advance(Duration delta) {
            current.updateAndGet(now -> now.plus(delta));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}
