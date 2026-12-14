package dev.flowpilot.domain.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.model.TaskStatus;
import org.junit.jupiter.api.Test;

class FlowpilotExceptionTest {

    @Test
    void baseExceptionShouldBeUncheckedAndPreserveMessageErrorCodeAndCause() {
        IllegalStateException rootCause = new IllegalStateException("disk full");
        FlowpilotException plain = new FlowpilotException("Generic error");
        FlowpilotException wrapped = new FlowpilotException("CUSTOM_CODE", "Operation failed", rootCause);

        assertThat(plain).isInstanceOf(RuntimeException.class);
        assertThat(plain.getErrorCode()).isEqualTo("FLOWPILOT_ERROR");
        assertThat(plain.getMessage()).isEqualTo("Generic error");
        assertThat(plain.getCause()).isNull();

        assertThat(wrapped.getErrorCode()).isEqualTo("CUSTOM_CODE");
        assertThat(wrapped.getMessage()).isEqualTo("Operation failed");
        assertThat(wrapped.getCause()).isSameAs(rootCause);
    }

    @Test
    void baseExceptionShouldRejectNullOrBlankMessagesAndErrorCodes() {
        assertThatThrownBy(() -> new FlowpilotException(null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FlowpilotException("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FlowpilotException("  ", "Valid message"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void specificExceptionHierarchyShouldPreserveInheritanceAndDiagnosticContext() {
        RuntimeException cause = new RuntimeException("io error");

        ConfigurationException configEx = new ConfigurationException("Missing project.yaml", cause);
        DagValidationException dagEx = new DagValidationException("Cycle: TASK-011 -> TASK-012 -> TASK-011");
        AdapterException retryableAdapterEx = new AdapterException("Rate limited", true);
        AdapterUnavailableException unavailableEx = new AdapterUnavailableException("agy CLI missing", cause);
        VerificationException verificationEx = new VerificationException("Command exited with 1");
        IllegalStateTransitionException transitionEx = new IllegalStateTransitionException(
                TaskStatus.RUNNING, TaskStatus.COMPLETED, "VERIFYING stage is mandatory");
        DuplicateSubmissionException duplicateEx = new DuplicateSubmissionException("Duplicate key run-1:TASK-012:1");
        LeaseConflictException leaseEx = new LeaseConflictException("Lease held by pid-1234");
        SecurityPolicyException securityEx = new SecurityPolicyException("Denylisted command blocked");

        assertThat(configEx).isInstanceOf(FlowpilotException.class).hasCause(cause);
        assertThat(configEx.getErrorCode()).isEqualTo("CONFIGURATION_ERROR");
        assertThat(dagEx).isInstanceOf(FlowpilotException.class);
        assertThat(dagEx.getErrorCode()).isEqualTo("DAG_VALIDATION_ERROR");

        assertThat(retryableAdapterEx).isInstanceOf(FlowpilotException.class);
        assertThat(retryableAdapterEx.isRetryable()).isTrue();

        assertThat(unavailableEx)
                .isInstanceOf(AdapterException.class)
                .isInstanceOf(FlowpilotException.class)
                .hasCause(cause);
        assertThat(unavailableEx.isRetryable()).isFalse();
        assertThat(unavailableEx.getErrorCode()).isEqualTo("ADAPTER_UNAVAILABLE");

        assertThat(verificationEx).isInstanceOf(FlowpilotException.class);
        assertThat(duplicateEx).isInstanceOf(FlowpilotException.class);
        assertThat(leaseEx).isInstanceOf(FlowpilotException.class);
        assertThat(securityEx).isInstanceOf(FlowpilotException.class);

        assertThat(transitionEx).isInstanceOf(FlowpilotException.class);
        assertThat(transitionEx.getFromStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(transitionEx.getToStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(transitionEx.getMessage())
                .contains("RUNNING")
                .contains("COMPLETED")
                .contains("VERIFYING");
    }
}
