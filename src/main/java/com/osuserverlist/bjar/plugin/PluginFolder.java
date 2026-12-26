package com.osuserverlist.bjar.plugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

import org.pf4j.JarPluginManager;
import org.pf4j.JarPluginRepository;
import org.pf4j.PluginManager;
import org.pf4j.PluginRepository;
import org.pf4j.PluginStatusProvider;
import org.pf4j.PluginWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The plugins folder that bancho.jar, lazer.jar and koneko-web share.
 *
 * <p>The three servers each carry a copy of this class, because they share no library. Keep the copies the same.</p>
 *
 * <pre>
 * *.jar                 the plugins
 * state.json            what the admin panel turned off or removed; only koneko-web writes it
 * status/{server}.json  what each server started, written by that server
 * data/{plugin id}/     private to the plugin
 * </pre>
 */
public final class PluginFolder {

    /** Raised when the plugin API changes in a way old servers cannot run. */
    public static final int API = 1;

    private static final Logger logger = LoggerFactory.getLogger("Plugins");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The plugin API of any of the three servers: a class missing one of these was written for another server. */
    private static final Pattern PLUGIN_API =
            Pattern.compile("com[./]osuserverlist[./](bjar|lazer|koneko)[./]plugin[./]api[./].*");

    /**
     * @param disabled plugin ids that are turned off
     * @param removed  file names that must not be loaded any more; a jar that is in use cannot be deleted on Windows
     */
    public record State(Set<String> disabled, Set<String> removed) {
        public static State empty() {
            return new State(Set.of(), Set.of());
        }
    }

    private PluginFolder() {
    }

    public static State readState(Path folder) {
        Path file = folder.resolve("state.json");
        if (!Files.exists(file)) {
            return State.empty();
        }

        try {
            JsonNode json = MAPPER.readTree(file.toFile());
            return new State(strings(json.path("disabled")), strings(json.path("removed")));
        } catch (IOException e) {
            logger.error("<{}> cannot be read; no plugin counts as turned off or removed", file, e);
            return State.empty();
        }
    }

    private static Set<String> strings(JsonNode array) {
        Set<String> values = new HashSet<>();
        array.forEach(value -> values.add(value.asText()));
        return values;
    }

    /** A PF4J manager for this folder that obeys {@code state.json} instead of PF4J's own disabled.txt. */
    public static JarPluginManager manager(Path folder, State state) {
        // Anonymous on purpose: PF4J calls both methods from its constructor, before a subclass field would be set.
        return new JarPluginManager(folder) {
            @Override
            protected PluginRepository createPluginRepository() {
                JarPluginRepository repository = new JarPluginRepository(getPluginsRoots());
                repository.setFilter(file -> file.isFile() && file.getName().endsWith(".jar")
                        && !state.removed().contains(file.getName()));
                // Of two jars with the same id the newer file wins.
                repository.setComparator(Comparator.comparingLong(java.io.File::lastModified).reversed());
                return repository;
            }

            @Override
            protected PluginStatusProvider createPluginStatusProvider() {
                return new PluginStatusProvider() {
                    @Override
                    public boolean isPluginDisabled(String pluginId) {
                        return state.disabled().contains(pluginId);
                    }

                    @Override
                    public void disablePlugin(String pluginId) {
                    }

                    @Override
                    public void enablePlugin(String pluginId) {
                    }
                };
            }
        };
    }

    /** Whether this server is new enough for the plugin. A jar that names no API version is accepted. */
    public static boolean supported(PluginWrapper plugin) {
        try (JarFile jar = new JarFile(plugin.getPluginPath().toFile())) {
            String wanted = jar.getManifest().getMainAttributes().getValue("OpenBancho-Api");
            return wanted == null || Integer.parseInt(wanted.trim()) <= API;
        } catch (IOException | NumberFormatException e) {
            logger.warn("<{}> does not name a usable plugin API version", plugin.getPluginId());
            return false;
        }
    }

    /**
     * Creates the extensions of one plugin that belong to this server.
     *
     * <p>PF4J's own lookup logs an error for every class it cannot load, which is the normal case for a jar that also
     * carries parts for the other servers.</p>
     */
    public static <E> List<E> extensions(PluginManager manager, String pluginId, Class<E> type) {
        List<E> found = new ArrayList<>();

        for (String name : manager.getExtensionClassNames(pluginId)) {
            Class<?> extension;
            try {
                extension = manager.getPluginClassLoader(pluginId).loadClass(name);
            } catch (ClassNotFoundException | NoClassDefFoundError e) {
                if (e.getMessage() == null || !PLUGIN_API.matcher(e.getMessage()).matches()) {
                    throw new IllegalStateException("The class <" + name + "> cannot be loaded", e);
                }
                continue;
            }

            if (type.isAssignableFrom(extension)) {
                found.add(type.cast(manager.getExtensionFactory().create(extension)));
            }
        }

        return found;
    }

    /** One line of {@code status/{server}.json}. State: started, failed, disabled or other-server. */
    public record Status(String version, String state) {
    }

    /** Tells the admin panel what this server runs. The panel is a convenience, so a failure is only logged. */
    public static void writeStatus(Path folder, String server, Map<String, Status> plugins) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("startedAt", Instant.now().toString());
        json.put("plugins", plugins);

        try {
            writeAtomically(folder.resolve("status").resolve(server + ".json"), MAPPER.writeValueAsBytes(json));
        } catch (IOException e) {
            logger.warn("Could not write the plugin status to <{}>: {}", folder, e.toString());
        }
    }

    static void writeAtomically(Path file, byte[] content) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.write(temporary, content);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
