package net.guizhanss.fastmachines;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.byteflux.libby.LibraryManager;
import net.byteflux.libby.logging.LogLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RuntimeLibrariesTest {
    private static final String STDLIB = "org/jetbrains/kotlin/kotlin-stdlib/2.4.10/kotlin-stdlib-2.4.10.jar";
    private static final String REFLECT = "org/jetbrains/kotlin/kotlin-reflect/2.4.10/kotlin-reflect-2.4.10.jar";
    private static final String SUCCESS = "Loaded all required libraries.";

    @TempDir
    Path directory;

    private final Map<String, Integer> responses = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<LogRecord> records = new ArrayList<>();
    private HttpServer server;
    private Logger logger;
    private byte[] jar;

    @BeforeEach
    void startRepository() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("fixture.txt"));
            zip.write("Local download fixture; native CI checks real Kotlin classes.".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        jar = bytes.toByteArray();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(path);
            int status = responses.getOrDefault(path, 503);
            exchange.sendResponseHeaders(status, status == 200 ? jar.length : -1);
            if (status == 200) {
                exchange.getResponseBody().write(jar);
            }
            exchange.close();
        });
        server.start();
        logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.INFO);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                records.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
    }

    @AfterEach
    void stopRepository() {
        server.stop(0);
    }

    @Test
    void defaultFallsBackForBothLibrariesAndReportsActualHttpCause() throws IOException {
        allow("mirror", STDLIB, REFLECT);
        RecordingManager manager = new RecordingManager();

        assertTrue(RuntimeLibraries.load(logger, null, () -> manager));

        assertEquals(List.of(RuntimeLibraries.MAVEN_CENTRAL, RuntimeLibraries.CENTRAL_MIRROR), manager.configured);
        assertEquals(List.of("/central/" + STDLIB, "/mirror/" + STDLIB,
            "/central/" + REFLECT, "/mirror/" + REFLECT), requests);
        assertEquals(2, manager.classpath.size());
        for (Path path : manager.classpath) {
            assertArrayEquals(jar, Files.readAllBytes(path));
        }
        assertEquals(1, count(SUCCESS));
        assertTrue(records.stream().anyMatch(record -> record.getLevel() == Level.WARNING
            && record.getThrown() != null && record.getThrown().getMessage().contains("503")),
            "HTTP cause must remain visible at the normal INFO console threshold");
    }

    @Test
    void successfulPrimaryDoesNotContactMirror() {
        allow("central", STDLIB, REFLECT);
        RecordingManager manager = new RecordingManager();

        assertTrue(RuntimeLibraries.load(logger, null, () -> manager));

        assertEquals(List.of("/central/" + STDLIB, "/central/" + REFLECT), requests);
        assertEquals(2, manager.classpath.size());
    }

    @Test
    void explicitRepositoryIsExclusiveEvenWhenItFails() {
        allow("central", STDLIB, REFLECT);
        allow("mirror", STDLIB, REFLECT);
        RecordingManager manager = new RecordingManager();
        String configured = repository("private");

        assertFalse(RuntimeLibraries.load(logger, configured, () -> manager));

        assertEquals(List.of(configured), manager.configured);
        assertEquals(List.of("/private/" + STDLIB), requests);
        assertTrue(manager.classpath.isEmpty());
        assertEquals(0, count(SUCCESS));
        assertFailureLogged();
    }

    @Test
    void explicitRepositoryCanLoadBothLibrariesWithoutDefaults() {
        allow("private", STDLIB, REFLECT);
        RecordingManager manager = new RecordingManager();
        String configured = repository("private");

        assertTrue(RuntimeLibraries.load(logger, configured, () -> manager));

        assertEquals(List.of(configured), manager.configured);
        assertEquals(List.of("/private/" + STDLIB, "/private/" + REFLECT), requests);
    }

    @Test
    void invalidExplicitRepositoryDoesNotSilentlyUseDefaults() {
        RecordingManager manager = new RecordingManager();

        assertFalse(RuntimeLibraries.load(logger, "", () -> manager));

        assertEquals(List.of(""), manager.configured);
        assertTrue(requests.isEmpty());
        assertTrue(manager.classpath.isEmpty());
        assertFailureLogged();
    }

    @Test
    void missingReflectCannotReportSuccessfulBootstrapAfterStdlibLoaded() {
        allow("central", STDLIB);
        RecordingManager manager = new RecordingManager();

        assertFalse(RuntimeLibraries.load(logger, null, () -> manager));

        assertEquals(List.of("/central/" + STDLIB, "/central/" + REFLECT, "/mirror/" + REFLECT), requests);
        assertEquals(1, manager.classpath.size());
        assertEquals(0, count(SUCCESS));
        assertFailureLogged();
    }

    @Test
    void unavailableDefaultsFailWithoutStartingTheSecondLibrary() {
        RecordingManager manager = new RecordingManager();

        assertFalse(RuntimeLibraries.load(logger, null, () -> manager));

        assertEquals(List.of("/central/" + STDLIB, "/mirror/" + STDLIB), requests);
        assertTrue(manager.classpath.isEmpty());
        assertEquals(0, count(SUCCESS));
        assertFailureLogged();
    }

    @Test
    void existingVersionedCacheWorksWithNoRepositoryAccess() {
        allow("central", STDLIB, REFLECT);
        assertTrue(RuntimeLibraries.load(logger, null, RecordingManager::new));
        requests.clear();
        responses.clear();
        RecordingManager restarted = new RecordingManager();

        assertTrue(RuntimeLibraries.load(logger, null, () -> restarted));

        assertTrue(requests.isEmpty());
        assertEquals(2, restarted.classpath.size());
    }

    @Test
    void classloaderInitializationFailureReturnsFalseWithCause() {
        IllegalStateException failure = new IllegalStateException("fixture: classloader inaccessible");

        assertFalse(RuntimeLibraries.load(logger, null, () -> { throw failure; }));

        assertTrue(requests.isEmpty());
        assertEquals(0, count(SUCCESS));
        assertTrue(records.stream().anyMatch(record -> record.getThrown() == failure));
    }

    @Test
    void classpathLinkageFailureCannotReportSuccessfulBootstrap() {
        allow("central", STDLIB, REFLECT);
        RecordingManager manager = new RecordingManager() {
            @Override
            protected void addToClasspath(Path path) {
                throw new NoClassDefFoundError("fixture: classpath failure");
            }
        };

        assertFalse(RuntimeLibraries.load(logger, null, () -> manager));

        assertEquals(List.of("/central/" + STDLIB), requests);
        assertEquals(0, count(SUCCESS));
        assertFailureLogged();
    }

    private void allow(String repository, String... artifacts) {
        for (String artifact : artifacts) {
            responses.put("/" + repository + "/" + artifact, 200);
        }
    }

    private String repository(String name) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/" + name + "/";
    }

    private long count(String message) {
        return records.stream().filter(record -> record.getMessage().equals(message)).count();
    }

    private void assertFailureLogged() {
        LogRecord failure = records.stream()
            .filter(record -> record.getMessage().equals(
                "Required Kotlin libraries could not be loaded; FastMachines will remain disabled."))
            .findFirst().orElseThrow();
        assertEquals(Level.SEVERE, failure.getLevel());
        assertNotNull(failure.getThrown());
    }

    private class RecordingManager extends LibraryManager {
        final List<String> configured = new ArrayList<>();
        final List<Path> classpath = new ArrayList<>();

        RecordingManager() {
            super(new RuntimeLibraries.BootstrapLogAdapter(RuntimeLibrariesTest.this.logger),
                RuntimeLibrariesTest.this.directory, "libraries");
            setLogLevel(LogLevel.DEBUG);
        }

        @Override
        public void addRepository(String url) {
            configured.add(url);
            // Exercise the real Libby downloader using local HTTP responses, never external hosts.
            if (url.equals(RuntimeLibraries.MAVEN_CENTRAL)) {
                super.addRepository(repository("central"));
            } else if (url.equals(RuntimeLibraries.CENTRAL_MIRROR)) {
                super.addRepository(repository("mirror"));
            } else {
                super.addRepository(url);
            }
        }

        @Override
        protected void addToClasspath(Path path) {
            classpath.add(path);
        }
    }
}
