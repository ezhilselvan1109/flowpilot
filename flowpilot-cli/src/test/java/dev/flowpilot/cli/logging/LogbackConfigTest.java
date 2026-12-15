package dev.flowpilot.cli.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.Logger;
import org.w3c.dom.Document;

class LogbackConfigTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void logbackXmlShouldBeWellFormedAndEmitValidJsonLinesWithMdcFields(@TempDir Path tempDir) throws Exception {
        try (InputStream xmlStream = getClass().getClassLoader().getResourceAsStream("logback.xml")) {
            assertThat(xmlStream).isNotNull();
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document doc = factory.newDocumentBuilder().parse(xmlStream);
            assertThat(doc.getDocumentElement().getTagName()).isEqualTo("configuration");
        }

        String statuses;
        LoggerContext context = new LoggerContext();
        LogbackMDCAdapter mdcAdapter = new LogbackMDCAdapter();
        context.setMDCAdapter(mdcAdapter);
        try {
            context.putProperty("flowpilot.log.dir", tempDir.toAbsolutePath().toString().replace('\\', '/'));
            context.putProperty("flowpilot.log.file", "flowpilot-test");
            JoranConfigurator configurator = new JoranConfigurator();
            configurator.setContext(context);
            try (InputStream configStream = getClass().getClassLoader().getResourceAsStream("logback.xml")) {
                configurator.doConfigure(configStream);
            }

            Logger logger = context.getLogger("dev.flowpilot.cli.logging.TestLogger");
            mdcAdapter.put("runId", "run-014");
            mdcAdapter.put("taskId", "TASK-014");
            try {
                logger.info("Executing step {} safely", 1);
                logger.warn("Sample warning without secrets");
            } finally {
                mdcAdapter.clear();
            }
            statuses = context.getStatusManager().getCopyOfStatusList().stream()
                    .map(Object::toString)
                    .reduce((a, b) -> a + "\n" + b)
                    .orElse("none");
        } finally {
            context.stop();
        }

        Path logFile = tempDir.resolve("flowpilot-test.jsonl");
        assertThat(logFile).withFailMessage("Missing log file; statuses:\n%s", statuses).exists();

        List<String> lines = Files.readAllLines(logFile).stream()
                .filter(line -> !line.isBlank())
                .toList();
        assertThat(lines).withFailMessage("Empty log file; statuses:\n%s", statuses).hasSize(2);

        JsonNode first = OBJECT_MAPPER.readTree(lines.get(0));
        assertThat(first.hasNonNull("timestamp")).isTrue();
        assertThat(first.get("level").asText()).isEqualTo("INFO");
        assertThat(first.get("loggerName").asText()).isEqualTo("dev.flowpilot.cli.logging.TestLogger");
        assertThat(first.get("formattedMessage").asText()).isEqualTo("Executing step 1 safely");
        assertThat(first.path("mdc").path("runId").asText()).isEqualTo("run-014");
        assertThat(first.path("mdc").path("taskId").asText()).isEqualTo("TASK-014");

        JsonNode second = OBJECT_MAPPER.readTree(lines.get(1));
        assertThat(second.get("level").asText()).isEqualTo("WARN");
        assertThat(second.get("formattedMessage").asText()).isEqualTo("Sample warning without secrets");
    }
}
