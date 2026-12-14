package dev.flowpilot.workspace.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.model.ExecutionMode;
import dev.flowpilot.workspace.document.DocumentManager.DocumentCatalog;
import dev.flowpilot.workspace.document.DocumentRecord.DocumentCategory;
import dev.flowpilot.workspace.project.ProjectConfig;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocumentManagerTest {

    private static final String EMPTY_SHA256 =
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private final DocumentManager documentManager = new DocumentManager();
    private final ProjectManager projectManager = new ProjectManager();

    @Test
    void shouldIndexRepositoryDocsRulesTemplatesAndLoadConfiguredRulesAndTemplates() {
        Path repoRoot = findRepositoryRoot();

        DocumentCatalog catalog = documentManager.indexDocuments(repoRoot);
        assertThat(catalog.docs()).isNotEmpty();
        assertThat(catalog.rules()).hasSize(3)
                .extracting(DocumentRecord::relativePath)
                .containsExactly(
                        ".flowpilot/rules/coding-standards.md",
                        ".flowpilot/rules/security-policy.md",
                        ".flowpilot/rules/verification-rules.md");
        assertThat(catalog.templates()).hasSize(3)
                .extracting(DocumentRecord::relativePath)
                .containsExactly(
                        ".flowpilot/templates/adr-template.md",
                        ".flowpilot/templates/prompt-template.md",
                        ".flowpilot/templates/task-template.md");
        assertThat(catalog.findByRelativePath(".flowpilot/templates/prompt-template.md")).isPresent();
        assertThat(catalog.findByRelativePath("docs/does-not-exist.md")).isEmpty();

        // Active rules must preserve configured order in .flowpilot/project.yaml (coding, verification, security)
        List<DocumentRecord> activeRules = documentManager.loadActiveRules(repoRoot);
        assertThat(activeRules)
                .extracting(DocumentRecord::relativePath)
                .containsExactly(
                        ".flowpilot/rules/coding-standards.md",
                        ".flowpilot/rules/verification-rules.md",
                        ".flowpilot/rules/security-policy.md");

        String withoutExt = documentManager.loadTemplate(repoRoot, "prompt-template");
        String withExt = documentManager.loadTemplate(repoRoot, "prompt-template.md");
        assertThat(withoutExt)
                .isEqualTo(withExt)
                .contains("FLOWPILOT TASK EXECUTION PROMPT")
                .contains("{{task_objective}}");
    }

    @Test
    void shouldPreserveUtf8EnglishTamilMultilingualContentAndProduceConsistentSha256(@TempDir Path tempDir)
            throws Exception {
        Path ws = initWorkspace(tempDir.resolve("utf8-ws"));
        String tamilRule = "# விதி 1\nதமிழ் உரை — பாதுகாப்பு மற்றும் தரம்\nEnglish + 日本語 + Ümläut 🚀\n";
        String multilingualTemplate = "# வார்ப்புரு\nவணக்கம் {{task_id}}\nMulti-line ✓\n";
        String englishDoc = "# Architecture Overview\nClean hexagonal core.\n";

        writeUtf8(ws.resolve(".flowpilot/rules/tamil-rule.md"), tamilRule);
        writeUtf8(ws.resolve(".flowpilot/templates/prompt-template.md"), multilingualTemplate);
        writeUtf8(ws.resolve("docs/01-arch/overview.md"), englishDoc);
        writeProjectConfig(ws, List.of(".flowpilot/rules/tamil-rule.md"));

        ProjectConfig config = projectManager.loadProject(ws);
        List<DocumentRecord> rules = documentManager.loadActiveRules(config);
        assertThat(rules).singleElement().satisfies(rule -> {
            assertThat(rule.category()).isEqualTo(DocumentCategory.RULE);
            assertThat(rule.content()).isEqualTo(tamilRule);
            assertThat(rule.byteSize()).isEqualTo(tamilRule.getBytes(StandardCharsets.UTF_8).length);
            assertThat(rule.sha256Checksum())
                    .hasSize(64)
                    .matches("^[0-9a-f]{64}$")
                    .isEqualTo(expectedSha256(tamilRule))
                    .isEqualTo(DocumentManager.sha256Hex(tamilRule));
        });

        DocumentRecord templateRecord = documentManager.loadTemplateRecord(config, "prompt-template");
        assertThat(templateRecord.content()).isEqualTo(multilingualTemplate);
        assertThat(templateRecord.sha256Checksum()).isEqualTo(expectedSha256(multilingualTemplate));

        // Identical content produces identical checksum; changed content produces different checksum
        assertThat(DocumentManager.sha256Hex(tamilRule)).isEqualTo(DocumentManager.sha256Hex(tamilRule));
        assertThat(DocumentManager.sha256Hex(tamilRule + " ")).isNotEqualTo(DocumentManager.sha256Hex(tamilRule));

        DocumentCatalog catalog = documentManager.indexDocuments(config);
        assertThat(catalog.docs()).singleElement().satisfies(doc -> {
            assertThat(doc.relativePath()).isEqualTo("docs/01-arch/overview.md");
            assertThat(doc.content()).isEqualTo(englishDoc);
            assertThat(doc.sha256Checksum()).isEqualTo(expectedSha256(englishDoc));
        });
    }

    @Test
    void shouldPreserveActiveRuleOrderAndProduceDeterministicCatalogSorting(@TempDir Path tempDir)
            throws IOException {
        Path ws = initWorkspace(tempDir.resolve("order-ws"));
        writeUtf8(ws.resolve(".flowpilot/rules/z-first.md"), "first");
        writeUtf8(ws.resolve(".flowpilot/rules/a-second.md"), "second");
        writeUtf8(ws.resolve(".flowpilot/rules/m-third.md"), "third");
        writeUtf8(ws.resolve("docs/z-doc.md"), "z");
        writeUtf8(ws.resolve("docs/nested/a-doc.md"), "a");
        writeUtf8(ws.resolve("docs/nested/ignore.txt"), "non-markdown");
        writeUtf8(ws.resolve(".flowpilot/templates/b-tpl.md"), "b");
        writeUtf8(ws.resolve(".flowpilot/templates/a-tpl.md"), "a");

        // Configure rules in reverse/custom order
        writeProjectConfig(ws, List.of(
                ".flowpilot/rules/z-first.md",
                ".flowpilot/rules/a-second.md",
                ".flowpilot/rules/m-third.md"));

        List<DocumentRecord> activeRules = documentManager.loadActiveRules(ws);
        assertThat(activeRules)
                .extracting(DocumentRecord::relativePath)
                .containsExactly(
                        ".flowpilot/rules/z-first.md",
                        ".flowpilot/rules/a-second.md",
                        ".flowpilot/rules/m-third.md");

        DocumentCatalog catalog = documentManager.indexDocuments(ws);
        assertThat(catalog.docs())
                .extracting(DocumentRecord::relativePath)
                .containsExactly("docs/nested/a-doc.md", "docs/z-doc.md");
        assertThat(catalog.rules())
                .extracting(DocumentRecord::relativePath)
                .containsExactly(
                        ".flowpilot/rules/a-second.md",
                        ".flowpilot/rules/m-third.md",
                        ".flowpilot/rules/z-first.md");
        assertThat(catalog.templates())
                .extracting(DocumentRecord::relativePath)
                .containsExactly(
                        ".flowpilot/templates/a-tpl.md",
                        ".flowpilot/templates/b-tpl.md");
        assertThat(catalog.allDocuments())
                .extracting(DocumentRecord::relativePath)
                .containsExactly(
                        ".flowpilot/rules/a-second.md",
                        ".flowpilot/rules/m-third.md",
                        ".flowpilot/rules/z-first.md",
                        ".flowpilot/templates/a-tpl.md",
                        ".flowpilot/templates/b-tpl.md",
                        "docs/nested/a-doc.md",
                        "docs/z-doc.md");
    }

    @Test
    void shouldHandleEmptyDirectoriesEmptyFilesAndMissingConfiguredRulesOrTemplates(@TempDir Path tempDir)
            throws IOException {
        Path ws = initWorkspace(tempDir.resolve("empty-ws"));
        Files.createDirectories(ws.resolve("docs"));
        writeProjectConfig(ws, List.of());

        // Empty directories index cleanly with empty lists
        DocumentCatalog emptyCatalog = documentManager.indexDocuments(ws);
        assertThat(emptyCatalog.docs()).isEmpty();
        assertThat(emptyCatalog.rules()).isEmpty();
        assertThat(emptyCatalog.templates()).isEmpty();
        assertThat(emptyCatalog.allDocuments()).isEmpty();
        assertThat(documentManager.loadActiveRules(ws)).isEmpty();

        // Empty (0-byte) Markdown file produces empty content and deterministic empty SHA-256
        writeUtf8(ws.resolve("docs/empty.md"), "");
        DocumentCatalog withEmptyFile = documentManager.indexDocuments(ws);
        assertThat(withEmptyFile.docs()).singleElement().satisfies(doc -> {
            assertThat(doc.content()).isEmpty();
            assertThat(doc.byteSize()).isZero();
            assertThat(doc.sha256Checksum()).isEqualTo(EMPTY_SHA256);
        });

        // Missing template fails clearly without exposing host root directory path
        String hostMarker = ws.toAbsolutePath().toString();
        assertThatThrownBy(() -> documentManager.loadTemplate(ws, "nonexistent-template"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Template not found")
                .hasMessageContaining("nonexistent-template.md")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(hostMarker));

        // Missing active rule fails clearly (never silently skipped)
        writeProjectConfig(ws, List.of(".flowpilot/rules/missing-rule.md"));
        assertThatThrownBy(() -> documentManager.loadActiveRules(ws))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining(".flowpilot/rules/missing-rule.md")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(hostMarker));
    }

    @Test
    void shouldRejectInvalidTemplateNamesTraversalNullsMalformedUtf8AndUnreadableFiles(@TempDir Path tempDir)
            throws IOException {
        Path ws = initWorkspace(tempDir.resolve("invalid-ws"));
        writeProjectConfig(ws, List.of());
        String hostMarker = ws.toAbsolutePath().toString();

        // Invalid template names rejected before any filesystem access
        for (String invalidName : List.of(
                "",
                "   ",
                " prompt-template",
                "prompt-template ",
                "../secret",
                "..\\secret",
                "sub/template",
                "sub\\template",
                ".hidden",
                "bad..name",
                "C:secret",
                "/etc/passwd",
                "bad\0name",
                "*.md")) {
            assertThatThrownBy(() -> documentManager.loadTemplate(ws, invalidName))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Invalid template name")
                    .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(hostMarker));
        }

        // Null argument checks
        ProjectConfig validConfig = projectManager.loadProject(ws);
        assertThatThrownBy(() -> documentManager.indexDocuments((Path) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> documentManager.indexDocuments((ProjectConfig) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> documentManager.loadActiveRules((Path) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> documentManager.loadActiveRules((ProjectConfig) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> documentManager.loadTemplate((Path) null, "prompt-template"))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> documentManager.loadTemplate(ws, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> DocumentManager.sha256Hex(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DocumentManager(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DocumentRecord(" ", DocumentCategory.DOC, "ok", EMPTY_SHA256, 2))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> new DocumentRecord("docs/a.md", DocumentCategory.DOC, "ok", "bad-hash", 2))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> new DocumentRecord("docs/a.md", DocumentCategory.DOC, "ok", EMPTY_SHA256, -1))
                .isInstanceOf(ConfigurationException.class);

        // Path traversal via project configuration rejected
        writeProjectConfig(ws, List.of("../outside-rule.md"));
        assertThatThrownBy(() -> documentManager.loadActiveRules(ws))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("escapes workspace root");

        // Malformed UTF-8 bytes rejected cleanly
        Files.write(ws.resolve(".flowpilot/templates/bad-utf8.md"), new byte[] { (byte) 0xFF, (byte) 0xFE, 0x00 });
        writeProjectConfig(ws, List.of());
        assertThatThrownBy(() -> documentManager.loadTemplate(ws, "bad-utf8"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("Invalid UTF-8");

        // Directory placed at template file path rejected as missing/non-regular file
        Files.createDirectories(ws.resolve(".flowpilot/templates/dir-as-tpl.md"));
        assertThatThrownBy(() -> documentManager.loadTemplate(validConfig, "dir-as-tpl"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("not found");

        // POSIX unreadable file check when supported by filesystem
        Path unreadableRule = ws.resolve(".flowpilot/rules/unreadable.md");
        writeUtf8(unreadableRule, "secret rule");
        try {
            Files.setPosixFilePermissions(unreadableRule, PosixFilePermissions.fromString("---------"));
            writeProjectConfig(ws, List.of(".flowpilot/rules/unreadable.md"));
            assertThatThrownBy(() -> documentManager.loadActiveRules(ws))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Failed to read");
        } catch (UnsupportedOperationException ignored) {
            // POSIX file permissions are unavailable on standard Windows NTFS filesystems.
        }
    }

    @Test
    void shouldRejectExternalAndDanglingSymlinksWhenOsPermitsSymbolicLinks(@TempDir Path tempDir)
            throws IOException {
        Path probeTarget = Files.createDirectories(tempDir.resolve("probe-target"));
        createSymbolicLinkOrAssume(tempDir.resolve("probe-link"), probeTarget);

        Path externalDir = Files.createDirectories(tempDir.resolve("outside-dir"));
        Path externalFile = writeUtf8(externalDir.resolve("outside.md"), "# Outside");
        Path missingExternal = tempDir.resolve("missing-outside.md");

        // 1. Symlinked template pointing outside workspace
        Path ws1 = initWorkspace(tempDir.resolve("sym-tpl-ws"));
        writeProjectConfig(ws1, List.of());
        createSymbolicLinkOrAssume(ws1.resolve(".flowpilot/templates/evil.md"), externalFile);
        assertThatThrownBy(() -> documentManager.loadTemplate(ws1, "evil"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 2. Dangling symlink in active rules
        Path ws2 = initWorkspace(tempDir.resolve("sym-dangling-rule-ws"));
        createSymbolicLinkOrAssume(ws2.resolve(".flowpilot/rules/dangling.md"), missingExternal);
        writeProjectConfig(ws2, List.of(".flowpilot/rules/dangling.md"));
        assertThatThrownBy(() -> documentManager.loadActiveRules(ws2))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");

        // 3. External symlink file under docs/ rejected during indexing
        Path ws3 = initWorkspace(tempDir.resolve("sym-docs-ws"));
        writeProjectConfig(ws3, List.of());
        Files.createDirectories(ws3.resolve("docs"));
        createSymbolicLinkOrAssume(ws3.resolve("docs/leak.md"), externalFile);
        assertThatThrownBy(() -> documentManager.indexDocuments(ws3))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("symlink");
    }

    private Path initWorkspace(Path ws) {
        projectManager.initProject(ws);
        return ws;
    }

    private static void writeProjectConfig(Path ws, List<String> activeRules) throws IOException {
        StringBuilder rulesYaml = new StringBuilder();
        if (activeRules.isEmpty()) {
            rulesYaml.append("  active: []\n");
        } else {
            rulesYaml.append("  active:\n");
            for (String rule : activeRules) {
                rulesYaml.append("    - ").append(rule).append('\n');
            }
        }
        String yaml = """
                project:
                  id: doc-test
                  name: Document Test
                  version: 0.1.0
                  language: java
                  java_version: "21"
                  build_tool: maven
                  primary_doc_language: en
                paths:
                  docs_dir: docs
                  tasks_dir: tasks
                  workflows_dir: workflows
                  skills_dir: skills
                  rules_dir: .flowpilot/rules
                  templates_dir: .flowpilot/templates
                  database_file: .flowpilot/state.db
                  logs_dir: .flowpilot/logs
                defaults:
                  workflow: workflows/hybrid.yaml
                  execution_mode: HYBRID
                  preferred_adapter: antigravity-cli
                  fallback_adapters:
                    - python-sdk-bridge
                  allow_experimental_adapters: false
                  sandbox_enabled: true
                  max_prompt_tokens: 16000
                  task_timeout_seconds: 900
                  max_retries: 2
                rules:
                """ + rulesYaml + """
                verification:
                  require_independent_verification: true
                  command_allowlist_prefixes:
                    - mvn
                  command_denylist_patterns:
                    - "rm -rf /"
                """;
        writeUtf8(ProjectManager.configFilePath(ws), yaml);
    }

    private static Path writeUtf8(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static String expectedSha256(String content) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(content.getBytes(StandardCharsets.UTF_8)));
    }

    private static Path findRepositoryRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve(".flowpilot/project.yaml"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Unable to locate FLOWPILOT repository root");
    }

    private static void createSymbolicLinkOrAssume(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | SecurityException | FileSystemException ex) {
            Assumptions.assumeTrue(false,
                    "OS/user environment does not permit symbolic link creation: " + ex.getMessage());
        }
    }
}
