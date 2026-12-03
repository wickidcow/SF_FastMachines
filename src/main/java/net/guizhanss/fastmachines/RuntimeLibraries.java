package net.guizhanss.fastmachines;

import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.byteflux.libby.Library;
import net.byteflux.libby.LibraryManager;
import net.byteflux.libby.classloader.URLClassLoaderHelper;
import net.byteflux.libby.logging.LogLevel;
import net.byteflux.libby.logging.adapters.JDKLogAdapter;
import org.bukkit.plugin.Plugin;

/** Loads Kotlin without using Kotlin classes before its runtime is available. */
final class RuntimeLibraries {
    static final String KOTLIN_VERSION = "2.4.10";
    static final String MAVEN_CENTRAL = "https://repo.maven.apache.org/maven2/";
    static final String CENTRAL_MIRROR = "https://maven-central.storage-download.googleapis.com/maven2/";

    private RuntimeLibraries() {
    }

    static boolean load(Plugin plugin) {
        return load(plugin.getLogger(), System.getProperty("centralRepository"),
            () -> new RuntimeLibraryManager(plugin));
    }

    static boolean load(Logger logger, String centralRepository, Supplier<LibraryManager> managerFactory) {
        logger.info("Loading libraries, please wait...");
        try {
            LibraryManager manager = managerFactory.get();
            if (centralRepository == null) {
                manager.addRepository(MAVEN_CENTRAL);
                manager.addRepository(CENTRAL_MIRROR);
            } else {
                // An explicit override may be a private/offline mirror. Never bypass it.
                manager.addRepository(centralRepository);
            }
            manager.loadLibrary(kotlinLibrary("kotlin-stdlib"));
            manager.loadLibrary(kotlinLibrary("kotlin-reflect"));
            logger.info("Loaded all required libraries.");
            return true;
        } catch (RuntimeException | LinkageError failure) {
            logger.log(Level.SEVERE,
                "Required Kotlin libraries could not be loaded; FastMachines will remain disabled.", failure);
            logger.severe("Check the download errors above and -DcentralRepository=<url> if a repository override is needed.");
            return false;
        }
    }

    private static Library kotlinLibrary(String artifactId) {
        return Library.builder().groupId("org.jetbrains.kotlin")
            .artifactId(artifactId).version(KOTLIN_VERSION).build();
    }

    /** Retains GuizhanLib's shared cache and direct plugin-classloader loading. */
    private static final class RuntimeLibraryManager extends LibraryManager {
        private final URLClassLoaderHelper classLoader;

        private RuntimeLibraryManager(Plugin plugin) {
            super(new BootstrapLogAdapter(plugin.getLogger()), Path.of("."), "libraries");
            setLogLevel(LogLevel.DEBUG);
            classLoader = new URLClassLoaderHelper((URLClassLoader) plugin.getClass().getClassLoader(), this);
        }

        @Override
        protected void addToClasspath(Path path) {
            classLoader.addToClasspath(path);
        }
    }

    /** Libby's IO details are otherwise discarded at JUL FINE, even on final failure. */
    static final class BootstrapLogAdapter extends JDKLogAdapter {
        BootstrapLogAdapter(Logger logger) {
            super(logger);
        }

        @Override
        public void log(LogLevel level, String message) {
            super.log(level == LogLevel.DEBUG ? LogLevel.WARN : level, message);
        }

        @Override
        public void log(LogLevel level, String message, Throwable throwable) {
            super.log(level == LogLevel.DEBUG ? LogLevel.WARN : level, message, throwable);
        }
    }
}
