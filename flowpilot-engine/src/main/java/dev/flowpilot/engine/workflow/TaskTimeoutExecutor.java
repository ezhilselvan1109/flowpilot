package dev.flowpilot.engine.workflow;

import dev.flowpilot.domain.model.AgentOutcome;
import dev.flowpilot.domain.spi.ExecutionHandle;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Coordinates bounded waiting on an {@link ExecutionHandle} with cooperative cancellation,
 * graceful cancel window handling, and zero background thread leakage (DOC-303, TASK-043).
 */
final class TaskTimeoutExecutor {

    private TaskTimeoutExecutor() {
    }

    /**
     * Bounded wait outcome for a single agent execution attempt.
     */
    record AwaitResult(
            boolean timedOut,
            Optional<AgentOutcome> outcome,
            Optional<String> cancelError
    ) {
    }

    static AwaitResult awaitWithTimeout(
            ExecutionHandle handle,
            Duration timeout,
            Duration gracefulCancelWindow,
            AgentDispatcher dispatcher
    ) {
        Objects.requireNonNull(handle, "handle must not be null");
        Objects.requireNonNull(timeout, "timeout must not be null");
        Objects.requireNonNull(gracefulCancelWindow, "gracefulCancelWindow must not be null");
        Objects.requireNonNull(dispatcher, "dispatcher must not be null");

        CompletableFuture<AgentOutcome> completionFuture = new CompletableFuture<>();
        Thread awaitThread = Thread.ofVirtual()
                .name("flowpilot-await-" + handle.taskId().value())
                .start(() -> {
                    try {
                        completionFuture.complete(handle.awaitCompletion());
                    } catch (Throwable error) {
                        completionFuture.completeExceptionally(error);
                    }
                });

        try {
            AgentOutcome outcome = completionFuture.get(
                    Math.max(1L, timeout.toNanos()), TimeUnit.NANOSECONDS);
            return new AwaitResult(false, Optional.of(outcome), Optional.empty());
        } catch (TimeoutException timedOut) {
            Optional<String> cancelError = invokeCancelSafely(dispatcher, handle);
            Optional<AgentOutcome> gracefulOutcome = awaitGracefulShutdown(completionFuture, gracefulCancelWindow);
            awaitThread.interrupt();
            completionFuture.cancel(true);
            return new AwaitResult(true, gracefulOutcome, cancelError);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            invokeCancelSafely(dispatcher, handle);
            awaitThread.interrupt();
            completionFuture.cancel(true);
            return new AwaitResult(
                    false,
                    Optional.of(new AgentOutcome.Cancelled("Workflow wait thread interrupted")),
                    Optional.empty());
        } catch (ExecutionException execError) {
            Throwable cause = execError.getCause();
            String detail = cause != null && cause.getMessage() != null
                    ? cause.getMessage()
                    : (cause != null ? cause.getClass().getSimpleName() : "Execution failed");
            return new AwaitResult(
                    false,
                    Optional.of(new AgentOutcome.Failure("EXECUTION_ERROR", detail, false)),
                    Optional.empty());
        }
    }

    private static Optional<String> invokeCancelSafely(AgentDispatcher dispatcher, ExecutionHandle handle) {
        try {
            dispatcher.cancel(handle);
            return Optional.empty();
        } catch (RuntimeException ex) {
            String message = ex.getMessage() != null && !ex.getMessage().isBlank()
                    ? ex.getMessage()
                    : ex.getClass().getSimpleName();
            return Optional.of(message);
        }
    }

    private static Optional<AgentOutcome> awaitGracefulShutdown(
            CompletableFuture<AgentOutcome> future, Duration gracefulCancelWindow) {
        if (!gracefulCancelWindow.isPositive()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(
                    future.get(gracefulCancelWindow.toNanos(), TimeUnit.NANOSECONDS));
        } catch (TimeoutException | InterruptedException | ExecutionException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return Optional.empty();
        }
    }
}
