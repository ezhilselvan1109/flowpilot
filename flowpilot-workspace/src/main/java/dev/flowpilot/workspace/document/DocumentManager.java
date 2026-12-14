package dev.flowpilot.workspace.document;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.workspace.document.DocumentRecord.DocumentCategory;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Indexes workspace Markdown documentation, loads ordered active rules, and loads prompt/task
 * templates with strict UTF-8 decoding, deterministic SHA-256 checksums, and workspace boundary
 * containment (DOC-202, DOC-206, TASK-032).
 *
 * <p>Containment checks re-verify paths through {@link ProjectConfig} before reading files; however,
 * JVM {@link Path} validation cannot by itself eliminate concurrent filesystem races (TOCTOU)
 * between validation and read syscalls.
 */
public class DocumentManager {

    private static final Logger log = LoggerFactory.getLogger(DocumentManager.class);
    private static final String MARKDOWN_EXTENSION = ".md";
    private static final Pattern SAFE_TEMPLATE_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");
    private static final HexFormat LOWER_HEX = HexFormat.of();

    private final ProjectManager projectManager;

    /**
     * Creates a stateless {@code DocumentManager} backed by a default {@link ProjectManager}.
     */
    public DocumentManager() {
        this(new ProjectManager());
    }

    /**
     * Creates a {@code DocumentManager} delegating project configuration loading to {@code projectManager}.
     *
     * @param projectManager configured workspace loader
     */
    public DocumentManager(ProjectManager projectManager) {
        this.projectManager = Objects.requireNonNull(projectManager, "projectManager must not be null");
    }

    /**
     * Indexes project documentation ({@code docs_dir}), rules ({@code rules_dir/*.md}), and
     * templates ({@code templates_dir/*.md}) for {@code workspaceRoot}.
     *
     * @param workspaceRoot root directory of the FLOWPILOT workspace
     * @return deterministic, immutable {@link DocumentCatalog}
     * @throws ConfigurationException if configuration is invalid, files escape root, or files cannot be read
     */
    public DocumentCatalog indexDocuments(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        return indexDocuments(projectManager.loadProject(workspaceRoot));
    }

    /**
     * Indexes project documentation, rules, and templates for an already validated {@link ProjectConfig}.
     *
     * @param config validated workspace configuration
     * @return deterministic, immutable {@link DocumentCatalog}
     * @throws ConfigurationException if any indexed path escapes root or cannot be read
     */
    public DocumentCatalog indexDocuments(ProjectConfig config) {
        Objects.requireNonNull(config, "config must not be null");

        List<DocumentRecord> docs = indexMarkdownDirectory(
                config, config.resolvedDocsDir(), DocumentCategory.DOC, Integer.MAX_VALUE);
        List<DocumentRecord> rules = indexMarkdownDirectory(
                config, config.resolvedRulesDir(), DocumentCategory.RULE, 1);
        List<DocumentRecord> templates = indexMarkdownDirectory(
                config, config.resolvedTemplatesDir(), DocumentCategory.TEMPLATE, 1);

        log.debug("Indexed {} docs, {} rules, {} templates under workspace",
                docs.size(), rules.size(), templates.size());
        return new DocumentCatalog(docs, rules, templates);
    }

    /**
     * Loads active rules configured in {@code .flowpilot/project.yaml} under {@code workspaceRoot},
     * preserving the configured order.
     *
     * @param workspaceRoot root directory of the FLOWPILOT workspace
     * @return ordered list of active rule {@link DocumentRecord} entries
     * @throws ConfigurationException if configuration is invalid or any active rule is missing/unreadable/escaping
     */
    public List<DocumentRecord> loadActiveRules(Path workspaceRoot) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        return loadActiveRules(projectManager.loadProject(workspaceRoot));
    }

    /**
     * Loads active rules listed in {@code config.rules().active()}, preserving configured order.
     *
     * @param config validated workspace configuration
     * @return ordered list of active rule {@link DocumentRecord} entries
     * @throws ConfigurationException if any active rule is missing, unreadable, invalid UTF-8, or escapes root
     */
    public List<DocumentRecord> loadActiveRules(ProjectConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        List<String> activeRulePaths = config.rules().active();
        List<DocumentRecord> loaded = new ArrayList<>(activeRulePaths.size());
        for (String configuredRule : activeRulePaths) {
            Path resolvedRule = config.resolveFilePath(configuredRule);
            String relative = toRelativeSlashPath(config.workspaceRoot(), resolvedRule);
            loaded.add(readContainedMarkdownFile(config, resolvedRule, relative, DocumentCategory.RULE));
        }
        return List.copyOf(loaded);
    }

    /**
     * Loads a prompt or task template by name from the configured {@code templates_dir} under
     * {@code workspaceRoot} and returns its complete UTF-8 contents.
     *
     * @param workspaceRoot root directory of the FLOWPILOT workspace
     * @param templateName  template base name (e.g., {@code "prompt-template"}) or filename ({@code "prompt-template.md"})
     * @return complete UTF-8 template contents
     * @throws ConfigurationException if the template name is invalid, missing, unreadable, or escapes root
     */
    public String loadTemplate(Path workspaceRoot, String templateName) {
        return loadTemplateRecord(workspaceRoot, templateName).content();
    }

    /**
     * Loads a prompt or task template by name using an already validated {@link ProjectConfig}.
     *
     * @param config       validated workspace configuration
     * @param templateName template base name or filename
     * @return complete UTF-8 template contents
     * @throws ConfigurationException if the template name is invalid, missing, unreadable, or escapes root
     */
    public String loadTemplate(ProjectConfig config, String templateName) {
        return loadTemplateRecord(config, templateName).content();
    }

    /**
     * Loads a template by name under {@code workspaceRoot} along with its deterministic SHA-256 checksum.
     *
     * @param workspaceRoot root directory of the FLOWPILOT workspace
     * @param templateName  template base name or filename
     * @return immutable {@link DocumentRecord} for the template
     * @throws ConfigurationException if the template name is invalid, missing, unreadable, or escapes root
     */
    public DocumentRecord loadTemplateRecord(Path workspaceRoot, String templateName) {
        Objects.requireNonNull(workspaceRoot, "workspaceRoot must not be null");
        Objects.requireNonNull(templateName, "templateName must not be null");
        return loadTemplateRecord(projectManager.loadProject(workspaceRoot), templateName);
    }

    /**
     * Loads a template by name from {@code config.resolvedTemplatesDir()} along with its SHA-256 checksum.
     *
     * @param config       validated workspace configuration
     * @param templateName template base name or filename
     * @return immutable {@link DocumentRecord} for the template
     * @throws ConfigurationException if the template name is invalid, missing, unreadable, or escapes root
     */
    public DocumentRecord loadTemplateRecord(ProjectConfig config, String templateName) {
        Objects.requireNonNull(config, "config must not be null");
        String fileName = validateAndNormalizeTemplateName(templateName);

        Path templatesDir = config.resolvedTemplatesDir();
        if (!Files.exists(templatesDir, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(templatesDir)) {
            throw new ConfigurationException("Template not found: '" + fileName + "'");
        }

        String relativeTemplatePath = toRelativeSlashPath(
                config.workspaceRoot(), templatesDir.resolve(fileName));
        Path resolvedTemplate = config.resolveFilePath(relativeTemplatePath);

        if (Files.isSymbolicLink(resolvedTemplate) && !Files.exists(resolvedTemplate)) {
            throw new ConfigurationException("Template file is a dangling symlink: '" + fileName + "'");
        }
        if (!Files.exists(resolvedTemplate, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(resolvedTemplate)) {
            throw new ConfigurationException("Template not found: '" + fileName + "'");
        }

        verifyContainmentInsideDirectory(templatesDir, resolvedTemplate, fileName);
        return readContainedMarkdownFile(config, resolvedTemplate, relativeTemplatePath, DocumentCategory.TEMPLATE);
    }

    /**
     * Computes the canonical 64-character lowercase hexadecimal SHA-256 checksum of UTF-8 {@code content}.
     *
     * @param content non-null UTF-8 text content
     * @return lowercase 64-character hex SHA-256 digest
     */
    public static String sha256Hex(String content) {
        Objects.requireNonNull(content, "content must not be null");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            return LOWER_HEX.formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable in JVM", ex);
        }
    }

    private List<DocumentRecord> indexMarkdownDirectory(
            ProjectConfig config,
            Path directory,
            DocumentCategory category,
            int maxDepth
    ) {
        if (Files.isSymbolicLink(directory) && !Files.exists(directory)) {
            String relDir = toRelativeSlashPath(config.workspaceRoot(), directory);
            throw new ConfigurationException("Configured document path is a dangling symlink: " + relDir);
        }
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        if (!Files.isDirectory(directory)) {
            String relDir = toRelativeSlashPath(config.workspaceRoot(), directory);
            throw new ConfigurationException("Configured document path is not a directory: " + relDir);
        }

        Path realWorkspaceRoot = resolveRealPathSafely(config.workspaceRoot(), "workspace root");
        Path realDirRoot = resolveRealPathSafely(directory, toRelativeSlashPath(config.workspaceRoot(), directory));
        if (!realDirRoot.startsWith(realWorkspaceRoot)) {
            throw new ConfigurationException("Configured document directory escapes workspace root");
        }

        List<Path> discoveredFiles = new ArrayList<>();
        try {
            Files.walkFileTree(directory, EnumSet.noneOf(java.nio.file.FileVisitOption.class), maxDepth,
                    new SimpleFileVisitor<>() {
                        @Override
                        public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                            String relDir = toRelativeSlashPath(config.workspaceRoot(), dir);
                            if (!dir.equals(config.workspaceRoot()) && !relDir.isEmpty()) {
                                config.resolvePath(relDir);
                            }
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                            String fileName = file.getFileName().toString();
                            if (fileName.toLowerCase(Locale.ROOT).endsWith(MARKDOWN_EXTENSION)) {
                                discoveredFiles.add(file);
                            }
                            return FileVisitResult.CONTINUE;
                        }

                        @Override
                        public FileVisitResult visitFileFailed(Path file, IOException exc) {
                            String relFile = toRelativeSlashPath(config.workspaceRoot(), file);
                            throw new ConfigurationException("Failed to access document: " + relFile, exc);
                        }
                    });
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            String relDir = toRelativeSlashPath(config.workspaceRoot(), directory);
            throw new ConfigurationException("Failed to index documents under directory: " + relDir, ex);
        }

        List<DocumentRecord> records = new ArrayList<>(discoveredFiles.size());
        for (Path file : discoveredFiles) {
            String rel = toRelativeSlashPath(config.workspaceRoot(), file);
            Path validated = config.resolveFilePath(rel);
            verifyContainmentInsideDirectory(directory, validated, rel);
            records.add(readContainedMarkdownFile(config, validated, rel, category));
        }

        records.sort(Comparator.comparing(DocumentRecord::relativePath));
        return List.copyOf(records);
    }

    private DocumentRecord readContainedMarkdownFile(
            ProjectConfig config,
            Path resolvedFile,
            String displayRelativePath,
            DocumentCategory category
    ) {
        if (Files.isSymbolicLink(resolvedFile) && !Files.exists(resolvedFile)) {
            throw new ConfigurationException("Document is a dangling symlink: " + displayRelativePath);
        }
        if (!Files.exists(resolvedFile, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(resolvedFile)) {
            throw new ConfigurationException("Document not found or not a regular file: " + displayRelativePath);
        }

        try {
            Path realRoot = config.workspaceRoot().toRealPath();
            Path realFile = resolvedFile.toRealPath();
            if (!realFile.startsWith(realRoot) || !Files.isRegularFile(realFile)) {
                throw new ConfigurationException("Document escapes workspace root: " + displayRelativePath);
            }

            byte[] rawBytes = Files.readAllBytes(realFile);
            String content = decodeStrictUtf8(rawBytes, displayRelativePath);
            String checksum = sha256Hex(content);
            return new DocumentRecord(displayRelativePath, category, content, checksum, rawBytes.length);
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to read document: " + displayRelativePath, ex);
        }
    }

    private static void verifyContainmentInsideDirectory(
            Path expectedDir,
            Path candidateFile,
            String displayName
    ) {
        try {
            Path realDir = expectedDir.toRealPath();
            if (Files.isSymbolicLink(candidateFile) && !Files.exists(candidateFile)) {
                throw new ConfigurationException("Document is a dangling symlink: " + displayName);
            }
            Path realFile = candidateFile.toRealPath();
            if (!realFile.startsWith(realDir) || realFile.equals(realDir)) {
                throw new ConfigurationException(
                        "Document resolves outside expected directory: " + displayName);
            }
        } catch (ConfigurationException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to verify containment for document: " + displayName, ex);
        }
    }

    private static String decodeStrictUtf8(byte[] bytes, String displayRelativePath) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw new ConfigurationException("Invalid UTF-8 encoding in document: " + displayRelativePath, ex);
        }
    }

    private static Path resolveRealPathSafely(Path path, String displayLabel) {
        try {
            return path.toRealPath();
        } catch (IOException ex) {
            throw new ConfigurationException("Failed to resolve canonical path for " + displayLabel, ex);
        }
    }

    private static String validateAndNormalizeTemplateName(String templateName) {
        Objects.requireNonNull(templateName, "templateName must not be null");
        if (templateName.isBlank() || !templateName.equals(templateName.trim())) {
            throw new ConfigurationException("Invalid template name: empty or surrounding whitespace");
        }
        if (templateName.indexOf('\0') >= 0
                || templateName.contains("..")
                || templateName.contains("/")
                || templateName.contains("\\")
                || !SAFE_TEMPLATE_NAME.matcher(templateName).matches()) {
            String sanitized = templateName.replaceAll("[\\p{Cntrl}]", "?");
            throw new ConfigurationException("Invalid template name: '" + sanitized + "'");
        }
        return templateName.toLowerCase(Locale.ROOT).endsWith(MARKDOWN_EXTENSION)
                ? templateName
                : templateName + MARKDOWN_EXTENSION;
    }

    private static String toRelativeSlashPath(Path workspaceRoot, Path target) {
        return workspaceRoot.toAbsolutePath().normalize()
                .relativize(target.toAbsolutePath().normalize())
                .toString()
                .replace('\\', '/');
    }

    /**
     * Immutable deterministic catalog of indexed project documentation, rules, and templates (DOC-202).
     *
     * @param docs      sorted Markdown documents under {@code docs_dir}
     * @param rules     sorted Markdown rule files under {@code rules_dir}
     * @param templates sorted Markdown template files under {@code templates_dir}
     */
    public record DocumentCatalog(
            List<DocumentRecord> docs,
            List<DocumentRecord> rules,
            List<DocumentRecord> templates
    ) {
        public DocumentCatalog {
            docs = List.copyOf(Objects.requireNonNull(docs, "docs must not be null"));
            rules = List.copyOf(Objects.requireNonNull(rules, "rules must not be null"));
            templates = List.copyOf(Objects.requireNonNull(templates, "templates must not be null"));
        }

        /**
         * Returns all indexed documents combined and sorted deterministically by {@link DocumentRecord#relativePath()}.
         *
         * @return immutable sorted list of all cataloged documents
         */
        public List<DocumentRecord> allDocuments() {
            List<DocumentRecord> combined = new ArrayList<>(docs.size() + rules.size() + templates.size());
            combined.addAll(docs);
            combined.addAll(rules);
            combined.addAll(templates);
            combined.sort(Comparator.comparing(DocumentRecord::relativePath));
            return List.copyOf(combined);
        }

        /**
         * Looks up an indexed document by normalized workspace-relative path.
         *
         * @param relativePath workspace-relative path using {@code /} separators
         * @return matching {@link DocumentRecord}, or empty if absent
         */
        public Optional<DocumentRecord> findByRelativePath(String relativePath) {
            Objects.requireNonNull(relativePath, "relativePath must not be null");
            String normalized = relativePath.replace('\\', '/');
            return allDocuments().stream()
                    .filter(doc -> doc.relativePath().equals(normalized))
                    .findFirst();
        }
    }
}
