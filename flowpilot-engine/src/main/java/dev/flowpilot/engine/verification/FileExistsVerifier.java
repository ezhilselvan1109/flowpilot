package dev.flowpilot.engine.verification;

import dev.flowpilot.domain.model.CheckResult;
import dev.flowpilot.domain.model.TaskDefinition;
import dev.flowpilot.domain.spi.Verifier;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Independent {@link Verifier} checking that every file declared in {@link TaskDefinition#expectedFiles()}
 * exists, is a non-empty regular file strictly contained inside canonical {@code workspaceRoot}, does not
 * traverse or follow external symbolic links (at any intermediate or final path segment), and obeys
 * optional phase-level extension restrictions (DOC-206, DOC-303, RULE-002, TASK-071).
 */
public class FileExistsVerifier implements Verifier {

    public static final String VERIFIER_NAME = "file-exists-verifier";
    static final int MAX_SYMLINK_DEPTH = 16;

    private static final Pattern WINDOWS_DRIVE_PREFIX = Pattern.compile("^[A-Za-z]:.*");

    private final Map<String, Set<String>> forbiddenExtensionsByPhase;
    private final FsOps fsOps;

    /**
     * Creates a {@code FileExistsVerifier} with default governance phase constraints
     * (e.g., {@code PHASE-00} forbids {@code .java} files per {@code RULE-002}).
     */
    public FileExistsVerifier() {
        this(Map.of("PHASE-00", Set.of(".java")), FsOps.SYSTEM);
    }

    /**
     * Creates a {@code FileExistsVerifier} with custom phase-level forbidden file extension rules.
     *
     * @param forbiddenExtensionsByPhase map from normalized uppercase phase ID (e.g., {@code PHASE-00})
     *                                   to forbidden lowercase extensions (e.g., {@code .java})
     */
    public FileExistsVerifier(Map<String, Set<String>> forbiddenExtensionsByPhase) {
        this(forbiddenExtensionsByPhase, FsOps.SYSTEM);
    }

    FileExistsVerifier(Map<String, Set<String>> forbiddenExtensionsByPhase, FsOps fsOps) {
        Objects.requireNonNull(forbiddenExtensionsByPhase, "forbiddenExtensionsByPhase must not be null");
        Map<String, Set<String>> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : forbiddenExtensionsByPhase.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                throw new IllegalArgumentException("Phase key must not be null or blank");
            }
            Set<String> exts = new LinkedHashSet<>();
            for (String ext : entry.getValue()) {
                if (ext != null && !ext.isBlank()) {
                    String trimmed = ext.trim().toLowerCase(Locale.ROOT);
                    exts.add(trimmed.startsWith(".") ? trimmed : "." + trimmed);
                }
            }
            normalized.put(entry.getKey().trim().toUpperCase(Locale.ROOT), Set.copyOf(exts));
        }
        this.forbiddenExtensionsByPhase = Map.copyOf(normalized);
        this.fsOps = Objects.requireNonNull(fsOps, "fsOps must not be null");
    }

    @Override
    public String verifierName() {
        return VERIFIER_NAME;
    }

    @Override
    public List<CheckResult> verify(TaskDefinition task, Path workspaceRoot) {
        Objects.requireNonNull(task, "task must not be null");
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");

        List<String> expectedFiles = task.expectedFiles();
        if (expectedFiles.isEmpty()) {
            return List.of(CheckResult.pass(
                    "expected-files",
                    "No expected files declared for task " + task.id().value()));
        }

        Path normalizedRoot = workspaceRoot.toAbsolutePath().normalize();
        Path realRoot;
        try {
            if (!fsOps.existsNoFollow(normalizedRoot) || !fsOps.isDirectory(normalizedRoot)) {
                return List.of(CheckResult.fail(
                        "workspace-root",
                        "Workspace root directory does not exist: " + normalizedRoot));
            }
            realRoot = fsOps.toRealPath(normalizedRoot);
        } catch (IOException ex) {
            return List.of(CheckResult.fail(
                    "workspace-root",
                    "Failed to canonicalize workspace root: " + ex.getMessage()));
        }

        Set<String> forbiddenExts = forbiddenExtensionsByPhase.getOrDefault(
                task.phase().trim().toUpperCase(Locale.ROOT), Set.of());

        List<CheckResult> results = new ArrayList<>(expectedFiles.size());
        for (String expected : expectedFiles) {
            results.add(verifySingleExpectedFile(task, normalizedRoot, realRoot, expected, forbiddenExts));
        }
        return List.copyOf(results);
    }

    private CheckResult verifySingleExpectedFile(
            TaskDefinition task,
            Path normalizedRoot,
            Path realRoot,
            String rawPath,
            Set<String> forbiddenExts
    ) {
        long startNanos = System.nanoTime();
        String sanitizedLabel = sanitizeCheckLabel(rawPath);
        String checkName = "file-exists:" + sanitizedLabel;

        try {
            Path verifiedFile = resolveContainedRegularFile(normalizedRoot, realRoot, rawPath);
            if (!fsOps.existsNoFollow(verifiedFile)) {
                return failTimed(checkName, "Expected file does not exist: " + sanitizedLabel, startNanos);
            }
            if (fsOps.isDirectory(verifiedFile)) {
                return failTimed(checkName, "Expected regular file but found directory: " + sanitizedLabel, startNanos);
            }
            if (!fsOps.isRegularFile(verifiedFile)) {
                return failTimed(checkName, "Expected regular file but path is not a regular file: " + sanitizedLabel, startNanos);
            }
            long byteSize = fsOps.size(verifiedFile);
            if (byteSize <= 0L) {
                return failTimed(checkName, "Expected non-empty file but size is 0 bytes: " + sanitizedLabel, startNanos);
            }

            String relNormalized = realRoot.relativize(verifiedFile).toString().replace('\\', '/');
            String lowerName = relNormalized.toLowerCase(Locale.ROOT);
            for (String forbiddenExt : forbiddenExts) {
                if (lowerName.endsWith(forbiddenExt)) {
                    return failTimed(
                            checkName,
                            "Phase constraint violation for " + task.phase()
                                    + ": extension '" + forbiddenExt + "' is forbidden (" + relNormalized + ")",
                            startNanos);
                }
            }

            long elapsedMillis = elapsedMillis(startNanos);
            return new CheckResult(
                    checkName,
                    true,
                    "Verified regular file (" + byteSize + " bytes): " + relNormalized,
                    elapsedMillis);
        } catch (BoundaryViolationException ex) {
            return failTimed(checkName, ex.getMessage(), startNanos);
        } catch (IOException ex) {
            return failTimed(
                    checkName,
                    "Unable to inspect expected file '" + sanitizedLabel + "': " + ex.getMessage(),
                    startNanos);
        }
    }

    private Path resolveContainedRegularFile(Path normalizedRoot, Path realRoot, String rawPath)
            throws IOException {
        if (rawPath == null || rawPath.isBlank()) {
            throw new BoundaryViolationException("Expected file path must not be blank");
        }
        String trimmed = rawPath.trim();
        if (trimmed.indexOf('\0') >= 0) {
            throw new BoundaryViolationException("Expected file path contains NUL character");
        }
        if (isNonRelativePathText(trimmed)) {
            throw new BoundaryViolationException(
                    "Expected file path escapes workspace root (non-relative path): " + trimmed);
        }

        String slashNormalized = trimmed.replace('\\', '/');
        Path parsedRelative;
        try {
            parsedRelative = Path.of(slashNormalized);
        } catch (InvalidPathException ex) {
            throw new BoundaryViolationException("Invalid expected file path syntax: " + trimmed);
        }
        if (parsedRelative.isAbsolute() || parsedRelative.getRoot() != null) {
            throw new BoundaryViolationException(
                    "Expected file path escapes workspace root (absolute path): " + trimmed);
        }

        Path lexicalResolved = normalizedRoot.resolve(parsedRelative).normalize();
        if (!lexicalResolved.startsWith(normalizedRoot) || lexicalResolved.equals(normalizedRoot)) {
            throw new BoundaryViolationException("Expected file path escapes workspace root: " + trimmed);
        }

        Deque<String> segments = new ArrayDeque<>(extractSegments(slashNormalized));
        Path current = realRoot;
        int symlinkHops = 0;

        while (!segments.isEmpty()) {
            String segment = segments.removeFirst();
            if (segment.isEmpty() || ".".equals(segment)) {
                continue;
            }
            if ("..".equals(segment)) {
                if (current.equals(realRoot)) {
                    throw new BoundaryViolationException("Expected file path escapes workspace root: " + trimmed);
                }
                Path parent = current.getParent();
                if (parent == null || !parent.startsWith(realRoot)) {
                    throw new BoundaryViolationException("Expected file path escapes workspace root: " + trimmed);
                }
                current = parent;
                continue;
            }

            Path next = current.resolve(segment);
            if (!next.startsWith(realRoot)) {
                throw new BoundaryViolationException("Expected file path escapes workspace root: " + trimmed);
            }

            if (fsOps.existsNoFollow(next) && fsOps.isSymbolicLink(next)) {
                symlinkHops++;
                if (symlinkHops > MAX_SYMLINK_DEPTH) {
                    throw new BoundaryViolationException(
                            "Symbolic link depth exceeded (" + MAX_SYMLINK_DEPTH + ") while checking: " + trimmed);
                }
                Path linkTarget = fsOps.readSymbolicLink(next);
                String targetSlash = linkTarget.toString().replace('\\', '/');
                if (targetSlash.isBlank() || targetSlash.indexOf('\0') >= 0) {
                    throw new BoundaryViolationException("Invalid symbolic link target encountered for: " + trimmed);
                }

                if (isNonRelativePathText(targetSlash) || linkTarget.isAbsolute()) {
                    List<String> rebased = rebaseAbsoluteTarget(normalizedRoot, realRoot, targetSlash, trimmed);
                    current = realRoot;
                    prependAll(segments, rebased);
                } else {
                    prependAll(segments, extractSegments(targetSlash));
                }
                continue;
            }
            current = next;
        }

        if (!current.startsWith(realRoot) || current.equals(realRoot)) {
            throw new BoundaryViolationException("Expected file path escapes or equals workspace root: " + trimmed);
        }

        // Canonical check against real filesystem after segment verification
        if (fsOps.existsNoFollow(current)) {
            Path realFile = fsOps.toRealPath(current);
            if (!realFile.startsWith(realRoot) || realFile.equals(realRoot)) {
                throw new BoundaryViolationException("Canonical file target escapes workspace root: " + trimmed);
            }
            return realFile;
        }
        return current;
    }

    private static List<String> rebaseAbsoluteTarget(
            Path normalizedRoot, Path realRoot, String targetSlash, String rawPath) {
        Path targetPath;
        try {
            targetPath = Path.of(targetSlash);
        } catch (InvalidPathException ex) {
            throw new BoundaryViolationException("Invalid symlink target path encountered for: " + rawPath);
        }
        if (targetPath.startsWith(realRoot)) {
            return extractSegments(realRoot.relativize(targetPath).toString().replace('\\', '/'));
        }
        if (targetPath.startsWith(normalizedRoot)) {
            return extractSegments(normalizedRoot.relativize(targetPath).toString().replace('\\', '/'));
        }
        throw new BoundaryViolationException("Symbolic link target escapes workspace root: " + rawPath);
    }

    private static void prependAll(Deque<String> deque, List<String> additions) {
        for (int i = additions.size() - 1; i >= 0; i--) {
            deque.addFirst(additions.get(i));
        }
    }

    private static List<String> extractSegments(String slashPath) {
        List<String> segments = new ArrayList<>();
        for (String part : slashPath.split("/")) {
            if (!part.isEmpty()) {
                segments.add(part);
            }
        }
        return segments;
    }

    private static boolean isNonRelativePathText(String value) {
        return value.startsWith("/")
                || value.startsWith("\\")
                || WINDOWS_DRIVE_PREFIX.matcher(value).matches();
    }

    private static String sanitizeCheckLabel(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return "<blank>";
        }
        return rawPath.trim().replace('\\', '/');
    }

    private static CheckResult failTimed(String checkName, String details, long startNanos) {
        return new CheckResult(checkName, false, details, elapsedMillis(startNanos));
    }

    private static long elapsedMillis(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static final class BoundaryViolationException extends RuntimeException {
        BoundaryViolationException(String message) {
            super(message);
        }
    }

    interface FsOps {
        FsOps SYSTEM = new FsOps() {
            @Override
            public boolean existsNoFollow(Path path) {
                return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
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
                return Files.isSymbolicLink(path);
            }

            @Override
            public Path readSymbolicLink(Path path) throws IOException {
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

        boolean existsNoFollow(Path path);

        boolean isDirectory(Path path);

        boolean isRegularFile(Path path);

        boolean isSymbolicLink(Path path);

        Path readSymbolicLink(Path path) throws IOException;

        Path toRealPath(Path path) throws IOException;

        long size(Path path) throws IOException;
    }
}
