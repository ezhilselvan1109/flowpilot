package dev.flowpilot.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.flowpilot.domain.exception.ConfigurationException;
import dev.flowpilot.domain.security.SecretRedactor;
import dev.flowpilot.domain.spi.AgentAdapter;
import dev.flowpilot.server.config.ProjectRegistry;
import dev.flowpilot.server.config.ServerConfig;
import dev.flowpilot.server.execution.RunExecutionSupervisor;
import dev.flowpilot.server.http.ApiErrorMapper;
import dev.flowpilot.server.http.ApiRequestRouter;
import dev.flowpilot.server.security.SecurityFilter;
import dev.flowpilot.server.service.DashboardService;
import dev.flowpilot.server.sse.ExecutionEventHub;
import dev.flowpilot.workspace.project.ProjectManager;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Embedded Java 21 {@link HttpServer} + virtual-thread host exposing the FLOWPILOT Web Dashboard
 * REST and SSE endpoints under {@code /api/v1} on loopback {@code 127.0.0.1:8080} by default
 * (DOC-207, ADR-012).
 */
public final class FlowpilotServer implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(FlowpilotServer.class);

    private final ServerConfig config;
    private final ProjectRegistry registry;
    private final ExecutionEventHub eventHub;
    private final RunExecutionSupervisor supervisor;
    private final DashboardService dashboardService;
    private final HttpServer httpServer;
    private final ExecutorService httpExecutor;
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private FlowpilotServer(
            ServerConfig config,
            ProjectRegistry registry,
            ExecutionEventHub eventHub,
            RunExecutionSupervisor supervisor,
            DashboardService dashboardService,
            HttpServer httpServer,
            ExecutorService httpExecutor
    ) {
        this.config = config;
        this.registry = registry;
        this.eventHub = eventHub;
        this.supervisor = supervisor;
        this.dashboardService = dashboardService;
        this.httpServer = httpServer;
        this.httpExecutor = httpExecutor;
    }

    public static FlowpilotServer create(ServerConfig config) throws IOException {
        return create(config, new ProjectManager(), List.of(), new SecretRedactor(), Clock.systemUTC());
    }

    public static FlowpilotServer create(
            ServerConfig config,
            ProjectManager projectManager,
            List<AgentAdapter> adapterOverrides,
            SecretRedactor redactor,
            Clock clock
    ) throws IOException {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(projectManager, "projectManager must not be null");
        Objects.requireNonNull(redactor, "redactor must not be null");
        Objects.requireNonNull(clock, "clock must not be null");

        ProjectRegistry registry = ProjectRegistry.initialize(config, projectManager, clock);
        ObjectMapper jsonMapper = new ObjectMapper();
        ExecutionEventHub eventHub = new ExecutionEventHub(
                config.sseRingBufferCapacity(), config.heartbeatInterval(), jsonMapper, redactor, clock);
        RunExecutionSupervisor supervisor = new RunExecutionSupervisor(
                eventHub, redactor, clock, adapterOverrides);
        DashboardService service = new DashboardService(registry, supervisor, eventHub, redactor, clock);
        SecurityFilter securityFilter = new SecurityFilter(config);
        ApiErrorMapper errorMapper = new ApiErrorMapper(redactor, clock);
        ApiRequestRouter router = new ApiRequestRouter(service, eventHub, securityFilter, errorMapper);

        HttpServer httpServer = HttpServer.create(new InetSocketAddress(config.host(), config.port()), 0);
        ExecutorService httpExecutor = Executors.newVirtualThreadPerTaskExecutor();
        httpServer.setExecutor(httpExecutor);
        httpServer.createContext(ApiRequestRouter.API_PREFIX, router);

        return new FlowpilotServer(
                config, registry, eventHub, supervisor, service, httpServer, httpExecutor);
    }

    /**
     * Starts listening for HTTP/SSE connections and prints startup instructions (including the
     * generated local bearer token once when no static token was configured).
     */
    public FlowpilotServer start() {
        return start(System.out);
    }

    public FlowpilotServer start(PrintStream startupOut) {
        if (!started.compareAndSet(false, true)) {
            return this;
        }
        httpServer.start();
        int boundPort = port();
        String baseUrl = "http://" + config.host() + ":" + boundPort + ApiRequestRouter.API_PREFIX;
        log.info("FLOWPILOT dashboard API server listening on {} ({} registered project(s))",
                baseUrl, registry.listProjects().size());
        if (startupOut != null) {
            startupOut.println("FLOWPILOT Dashboard Server started at " + baseUrl);
            startupOut.println("Registered projects: " + registry.listProjects().stream()
                    .map(ProjectRegistry.RegisteredProject::projectId).toList());
            if (config.tokenAutoGenerated()) {
                // Printed strictly once on local stdout; never written to logs or REST responses.
                startupOut.println("Generated local bearer token (copy now, shown once): " + config.bearerToken());
            }
            startupOut.flush();
        }
        return this;
    }

    public int port() {
        return httpServer.getAddress().getPort();
    }

    public String host() {
        return config.host();
    }

    public String baseUrl() {
        return "http://" + host() + ":" + port() + ApiRequestRouter.API_PREFIX;
    }

    public ProjectRegistry registry() {
        return registry;
    }

    public ExecutionEventHub eventHub() {
        return eventHub;
    }

    public RunExecutionSupervisor supervisor() {
        return supervisor;
    }

    public DashboardService dashboardService() {
        return dashboardService;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            supervisor.close();
        } finally {
            try {
                eventHub.close();
            } finally {
                httpServer.stop(1);
                httpExecutor.shutdownNow();
            }
        }
        log.info("FLOWPILOT dashboard API server stopped cleanly");
    }

    public static void main(String[] args) throws Exception {
        ServerConfig config = parseCliArgs(args);
        try (FlowpilotServer server = FlowpilotServer.create(config)) {
            CountDownLatch stopLatch = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.close();
                stopLatch.countDown();
            }, "flowpilot-server-shutdown"));
            server.start();
            stopLatch.await();
        }
    }

    static ServerConfig parseCliArgs(String[] args) {
        String configPath = null;
        String hostOverride = null;
        Integer portOverride = null;
        List<ServerConfig.ProjectRegistration> cliProjects = new ArrayList<>();

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--config" -> configPath = requireArgValue(args, ++i, "--config");
                case "--host" -> hostOverride = requireArgValue(args, ++i, "--host");
                case "--port" -> portOverride = Integer.parseInt(requireArgValue(args, ++i, "--port"));
                case "--project" -> {
                    String spec = requireArgValue(args, ++i, "--project");
                    int eq = spec.indexOf('=');
                    if (eq <= 0 || eq == spec.length() - 1) {
                        throw new ConfigurationException("Expected --project <id>=<workspacePath>");
                    }
                    String id = spec.substring(0, eq).trim();
                    Path ws = Path.of(spec.substring(eq + 1).trim()).toAbsolutePath().normalize();
                    cliProjects.add(new ServerConfig.ProjectRegistration(id, ws));
                }
                default -> throw new ConfigurationException("Unknown flowpilot-server option: " + arg);
            }
        }

        if (configPath != null) {
            ServerConfig loaded = ServerConfig.fromYamlFile(Path.of(configPath));
            if (hostOverride == null && portOverride == null && cliProjects.isEmpty()) {
                return loaded;
            }
            List<ServerConfig.ProjectRegistration> merged = new ArrayList<>(loaded.projects());
            merged.addAll(cliProjects);
            return new ServerConfig(
                    hostOverride != null ? hostOverride : loaded.host(),
                    portOverride != null ? portOverride : loaded.port(),
                    loaded.bearerToken(),
                    loaded.readOnlyToken(),
                    loaded.tokenAutoGenerated(),
                    loaded.allowedOrigins(),
                    loaded.maxRequestBytes(),
                    loaded.sseRingBufferCapacity(),
                    loaded.heartbeatInterval(),
                    merged
            );
        }

        return ServerConfig.forProjects(
                hostOverride != null ? hostOverride : ServerConfig.DEFAULT_HOST,
                portOverride != null ? portOverride : ServerConfig.DEFAULT_PORT,
                null,
                Optional.empty(),
                cliProjects,
                ServerConfig.DEFAULT_HEARTBEAT_INTERVAL
        );
    }

    private static String requireArgValue(String[] args, int index, String flag) {
        if (index >= args.length || args[index].isBlank()) {
            throw new ConfigurationException("Missing value for " + flag);
        }
        return args[index];
    }
}
