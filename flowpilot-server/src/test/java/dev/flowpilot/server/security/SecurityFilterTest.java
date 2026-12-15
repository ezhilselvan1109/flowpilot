package dev.flowpilot.server.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.server.config.ServerConfig;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;

class SecurityFilterTest {

    private static final String CONTROL_TOKEN = "ctrl-filter-token-123456";
    private static final String ORIGIN = "http://127.0.0.1:5173";

    private SecurityFilter newFilter(Path workspace) {
        ServerConfig config = new ServerConfig(
                "127.0.0.1",
                0,
                CONTROL_TOKEN,
                Optional.empty(),
                false,
                Set.of(ORIGIN),
                65536,
                64,
                Duration.ofSeconds(15),
                List.of(new ServerConfig.ProjectRegistration("alpha", workspace)));
        return new SecurityFilter(config);
    }

    @Test
    void enforcesJsonContentTypeOnlyForJsonBodyEndpoints(@TempDir Path tempDir) {
        SecurityFilter filter = newFilter(tempDir);

        for (String path : List.of(
                "/executions",
                "/executions/",
                "/executions/run-1/resume",
                "/approvals/appr-1/approve",
                "/approvals/appr-1/reject")) {
            assertThat(filter.authenticateAndAuthorize(
                    "POST", path, null, "Bearer " + CONTROL_TOKEN, ORIGIN, null))
                    .satisfies(d -> {
                        assertThat(d.permitted()).isFalse();
                        assertThat(d.statusCode()).isEqualTo(400);
                        assertThat(d.errorCode()).isEqualTo("INVALID_CONTENT_TYPE");
                    });

            assertThat(filter.authenticateAndAuthorize(
                    "POST", path, null, "Bearer " + CONTROL_TOKEN, ORIGIN, "application/json-patch+json"))
                    .satisfies(d -> {
                        assertThat(d.permitted()).isFalse();
                        assertThat(d.statusCode()).isEqualTo(400);
                        assertThat(d.errorCode()).isEqualTo("INVALID_CONTENT_TYPE");
                    });

            assertThat(filter.authenticateAndAuthorize(
                    "POST", path, null, "Bearer " + CONTROL_TOKEN, ORIGIN, "application/json; charset=utf-8")
                    .permitted()).isTrue();
        }

        for (String emptyPostPath : List.of(
                "/executions/run-1/pause",
                "/executions/run-1/cancel")) {
            assertThat(filter.authenticateAndAuthorize(
                    "POST", emptyPostPath, null, "Bearer " + CONTROL_TOKEN, ORIGIN, null)
                    .permitted()).isTrue();
        }

        // Backward-compatible 5-arg signature continues to allow empty POST and enforce PUT JSON
        assertThat(filter.authenticateAndAuthorize(
                "POST", null, "Bearer " + CONTROL_TOKEN, ORIGIN, null).permitted()).isTrue();
        assertThat(filter.authenticateAndAuthorize(
                "PUT", null, "Bearer " + CONTROL_TOKEN, ORIGIN, "text/plain"))
                .satisfies(d -> {
                    assertThat(d.permitted()).isFalse();
                    assertThat(d.statusCode()).isEqualTo(400);
                    assertThat(d.errorCode()).isEqualTo("INVALID_CONTENT_TYPE");
                });
    }
}
