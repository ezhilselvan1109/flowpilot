package dev.flowpilot.engine.verification;

import static org.assertj.core.api.Assertions.assertThat;

import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.domain.model.Priority;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.model.TaskId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileExistsVerifierTest {

    private final FileExistsVerifier verifier = new FileExistsVerifier();

    @Test
    void verifiesValidNonEmptyRelativeNormalizedFilesAndMultipleEntriesIndividually(@TempDir Path tempDir)
            throws Exception {
        Path docsDir = tempDir.resolve("docs");
        Files.createDirectories(docsDir);
        Files.writeString(docsDir.resolve("arch.md"), "# Architecture\nValid content", StandardCharsets.UTF_8);
        Files.writeString(docsDir.resolve("empty.md"), "", StandardCharsets.UTF_8);
        Files.createDirectories(tempDir.resolve("nested-dir"));

        TaskDefinition task = task("PHASE-01", List.of(
                "./docs/../docs/arch.md",
                "docs/missing.md",
                "docs/empty.md",
                "nested-dir"
        ));

        List<CheckResult> results = verifier.verify(task, tempDir);

        assertThat(results).hasSize(4);
        assertThat(results.get(0).passed()).isTrue();
        assertThat(results.get(0).checkName()).isEqualTo("file-exists:./docs/../docs/arch.md");
        assertThat(results.get(1).passed()).isFalse();
        assertThat(results.get(1).details()).contains("does not exist");
        assertThat(results.get(2).passed()).isFalse();
        assertThat(results.get(2).details()).contains("0 bytes");
        assertThat(results.get(3).passed()).isFalse();
        assertThat(results.get(3).details()).contains("directory");
    }

    @Test
    void rejectsTraversalAndExternalAbsolutePaths(@TempDir Path tempDir) throws Exception {
        Path workspace = tempDir.resolve("ws");
        Files.createDirectories(workspace);
        Path outsideFile = tempDir.resolve("secret.txt");
        Files.writeString(outsideFile, "outside secret", StandardCharsets.UTF_8);

        TaskDefinition task = task("PHASE-01", List.of(
                "../secret.txt",
                "sub/../../secret.txt",
                outsideFile.toAbsolutePath().toString()
        ));

        List<CheckResult> results = verifier.verify(task, workspace);

        assertThat(results).hasSize(3);
        assertThat(results).allSatisfy(result -> {
            assertThat(result.passed()).isFalse();
            assertThat(result.details()).contains("escapes workspace root");
        });
    }

    @Test
    void rejectsEscapingIntermediateAndFinalSymlinksDeterministically(@TempDir Path tempDir) throws Exception {
        Path rawWorkspace = tempDir.resolve("ws");
        Path outside = tempDir.resolve("outside");
        Files.createDirectories(rawWorkspace.resolve("safe"));
        Files.createDirectories(outside);
        Path workspace = rawWorkspace.toRealPath();
        Path outsideTarget = outside.resolve("escaped.txt");
        Files.writeString(outsideTarget, "external", StandardCharsets.UTF_8);
        Path internalTarget = workspace.resolve("safe/real.txt");
        Files.writeString(internalTarget, "internal content", StandardCharsets.UTF_8);

        Path symlinkDir = workspace.resolve("linked-dir");
        Path symlinkFile = workspace.resolve("linked-file.txt");
        Path internalSymlink = workspace.resolve("internal-link.txt");

        FileExistsVerifier.FsOps simulatedSymlinks = new FileExistsVerifier.FsOps() {
            @Override
            public boolean existsNoFollow(Path path) {
                Path norm = path.normalize();
                return norm.equals(symlinkDir)
                        || norm.equals(symlinkFile)
                        || norm.equals(internalSymlink)
                        || Files.exists(norm, LinkOption.NOFOLLOW_LINKS);
            }

            @Override
            public boolean isDirectory(Path path) {
                return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
            }

            @Override
            public boolean isRegularFile(Path path) {
                return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
            }

            @Override
            public boolean isSymbolicLink(Path path) {
                Path norm = path.normalize();
                return norm.equals(symlinkDir) || norm.equals(symlinkFile) || norm.equals(internalSymlink);
            }

            @Override
            public Path readSymbolicLink(Path path) throws IOException {
                Path norm = path.normalize();
                if (norm.equals(symlinkDir)) {
                    return Path.of("../outside");
                }
                if (norm.equals(symlinkFile)) {
                    return outsideTarget;
                }
                if (norm.equals(internalSymlink)) {
                    return Path.of("safe/real.txt");
                }
                return Files.readSymbolicLink(path);
            }

            @Override
            public Path toRealPath(Path path) throws IOException {
                return path.toRealPath();
            }

            @Override
            public long size(Path path) throws IOException {
                return Files.size(path);
            }
        };

        FileExistsVerifier simVerifier = new FileExistsVerifier(Map.of(), simulatedSymlinks);
        TaskDefinition task = task("PHASE-01", List.of(
                "linked-dir/escaped.txt",
                "linked-file.txt",
                "internal-link.txt"
        ));

        List<CheckResult> results = simVerifier.verify(task, workspace);

        assertThat(results).hasSize(3);
        assertThat(results.get(0).passed()).isFalse();
        assertThat(results.get(0).details()).contains("escapes workspace root");
        assertThat(results.get(1).passed()).isFalse();
        assertThat(results.get(1).details()).contains("escapes workspace root");
        assertThat(results.get(2).passed()).isTrue();
    }

    @Test
    void enforcesRealFilesystemSymlinkEscapeRejectionWhenSupportedByOs(@TempDir Path tempDir) throws Exception {
        Path workspace = tempDir.resolve("ws");
        Path outside = tempDir.resolve("outside");
        Files.createDirectories(workspace);
        Files.createDirectories(outside);
        Path outsideFile = outside.resolve("target.txt");
        Files.writeString(outsideFile, "secret", StandardCharsets.UTF_8);

        Path symlink = workspace.resolve("escape.txt");
        try {
            Files.createSymbolicLink(symlink, outsideFile);
        } catch (FileSystemException | UnsupportedOperationException | SecurityException osDenied) {
            Assumptions.assumeTrue(false, "OS denied symlink creation: " + osDenied.getMessage());
            return;
        }

        List<CheckResult> results = verifier.verify(task("PHASE-01", List.of("escape.txt")), workspace);
        assertThat(results).singleElement().satisfies(result -> {
            assertThat(result.passed()).isFalse();
            assertThat(result.details()).contains("escapes workspace root");
        });
    }

    @Test
    void enforcesOptionalPhaseConstraintsForbiddingJavaCodeInPhase00(@TempDir Path tempDir) throws Exception {
        Path srcDir = tempDir.resolve("src");
        Files.createDirectories(srcDir);
        Files.writeString(srcDir.resolve("Main.java"), "class Main {}", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("README.md"), "# Docs", StandardCharsets.UTF_8);

        List<CheckResult> results = verifier.verify(
                task("PHASE-00", List.of("src/Main.java", "README.md")),
                tempDir);

        assertThat(results).hasSize(2);
        assertThat(results.get(0).passed()).isFalse();
        assertThat(results.get(0).details()).contains("Phase constraint violation").contains(".java");
        assertThat(results.get(1).passed()).isTrue();

        FileExistsVerifier customVerifier = new FileExistsVerifier(Map.of("PHASE-DOC", Set.of(".exe", ".sh")));
        Files.writeString(tempDir.resolve("run.sh"), "#!/bin/sh", StandardCharsets.UTF_8);
        List<CheckResult> customResults = customVerifier.verify(
                task("PHASE-DOC", List.of("run.sh")), tempDir);
        assertThat(customResults).singleElement().satisfies(r -> assertThat(r.passed()).isFalse());
    }

    private static TaskDefinition task(String phase, List<String> expectedFiles) {
        return new TaskDefinition(
                new TaskId("TASK-071"),
                "Verify files",
                phase,
                Priority.HIGH,
                List.of(),
                ExecutionMode.AUTOMATIC,
                1,
                60,
                "Verify expected output files.",
                expectedFiles,
                List.of("Files exist and remain in workspace"),
                List.of("mvn test"),
                Map.of()
        );
    }
}
