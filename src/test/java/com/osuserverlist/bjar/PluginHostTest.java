package com.osuserverlist.bjar;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.plugin.PluginHost;
import com.osuserverlist.bjar.plugin.api.LoginAttempt;
import com.osuserverlist.bjar.plugin.api.ScoreSubmission;

class PluginHostTest {

    private static final String HELLO = "r.unrestrictNotice((id, name) -> \"hello \" + name);";

    @TempDir
    Path temp;

    private final PluginHost host = new PluginHost();

    @Test
    void startsOwnExtensionAndCollectsIt() throws Exception {
        banchoPlugin("hello", "1.0.0", "1", HELLO);
        start();
        assertEquals("started", state("hello"));
        assertEquals("hello peppy", host.unrestrictNotice(2, "peppy"));
        host.stop();
    }

    @Test
    void skipsExtensionOfAnotherServerQuietly() throws Exception {
        String api = "com.osuserverlist.koneko.plugin.api";
        plugin("site", "1.0.0", "1", "demo.Site", Map.of(
                api + ".KonekoExtension", "package " + api + "; public interface KonekoExtension {}",
                "demo.Site", "package demo; public class Site implements " + api + ".KonekoExtension {}"));
        start();
        assertEquals("other-server", state("site"));
        host.stop();
    }

    @Test
    void failedRegisterContributesNothing() throws Exception {
        banchoPlugin("broken", "1.0.0", "1", HELLO + " if (true) throw new IllegalStateException(\"no\");");
        start();
        assertEquals("failed", state("broken"));
        assertNull(host.unrestrictNotice(2, "peppy"));
        host.stop();
    }

    @Test
    void disabledAndRemovedAreNotStarted() throws Exception {
        banchoPlugin("off", "1.0.0", "1", HELLO);
        banchoPlugin("gone", "1.0.0", "1", HELLO);
        Files.writeString(folder().resolve("state.json"), "{\"disabled\":[\"off\"],\"removed\":[\"gone-1.0.0.jar\"]}");
        start();
        assertEquals("disabled", state("off"));
        assertTrue(status().path("plugins").path("gone").isMissingNode());
        assertNull(host.unrestrictNotice(2, "peppy"));
        host.stop();
    }

    @Test
    void damagedStateStillStarts() throws Exception {
        banchoPlugin("hello", "1.0.0", "1", HELLO);
        Files.writeString(folder().resolve("state.json"), "{\"disabled\":[");
        start();
        assertEquals("started", state("hello"));
        host.stop();
    }

    @Test
    void newerApiIsSkipped() throws Exception {
        banchoPlugin("future", "1.0.0", "2", HELLO);
        start();
        assertEquals("failed", state("future"));
        assertNull(host.unrestrictNotice(2, "peppy"));
        host.stop();
    }

    @Test
    void throwingListenerDoesNotEscape() throws Exception {
        banchoPlugin("rude", "1.0.0", "1", "r.onLogin(e -> { throw new IllegalStateException(); });"
                + "r.clientFlags((p, f) -> { throw new IllegalStateException(); });"
                + "r.loginCheck(a -> { throw new IllegalStateException(); });"
                + "r.scoreCheck(s -> { throw new IllegalStateException(); });"
                + "r.staffAction(\"x\", 1, () -> { throw new IllegalStateException(); });");
        start();
        assertDoesNotThrow(() -> host.loggedIn(null, null));
        assertNull(host.loginRefusal(null), "a broken check must not lock everybody out");
        assertNull(host.scoreRefusal(null));
        assertFalse(host.clientFlags(null, 1));
        assertTrue(host.staffActions(1).isEmpty());
        host.stop();
    }

    @Test
    void theFirstRefusalCounts() throws Exception {
        banchoPlugin("strict", "1.0.0", "1", "r.loginCheck(a -> null).loginCheck(a -> \"no \" + a.name()).loginCheck(a -> \"later\");"
                + "r.scoreCheck(s -> s.fields().isEmpty() ? \"empty\" : null);");
        start();
        assertEquals("no peppy", host.loginRefusal(new LoginAttempt(2, "peppy", 3, null)));
        assertEquals("empty", host.scoreRefusal(new ScoreSubmission(2, "peppy", java.util.List.of(), "", "", "", "", "")));
        assertNull(host.scoreRefusal(new ScoreSubmission(2, "peppy", java.util.List.of("x"), "", "", "", "", "")));
        host.stop();
    }

    @Test
    void addressesAndNamesCanBeRefused() throws Exception {
        banchoPlugin("guard", "1.0.0", "1", "r.addressCheck(ip -> { throw new IllegalStateException(); })"
                + ".addressCheck(ip -> ip.equals(\"192.0.2.1\") ? \"banned\" : null)"
                + ".nameCheck(name -> name.equals(\"admin\") ? \"taken\" : null);");
        start();
        assertEquals("banned", host.addressRefusal("192.0.2.1"));
        assertNull(host.addressRefusal("192.0.2.2"));
        assertNull(host.addressRefusal(null));
        assertEquals("taken", host.nameRefusal("admin"));
        assertNull(host.nameRefusal("peppy"));
        host.stop();
    }

    @Test
    void pluginsSeeEachOther() throws Exception {
        String ask = "r.unrestrictNotice((id, name) -> name + r.context().running(name));";
        banchoPlugin("asks", "1.0.0", "1", ask);
        banchoPlugin("other", "1.0.0", "1", "");
        banchoPlugin("off", "1.0.0", "1", "");
        Files.writeString(folder().resolve("state.json"), "{\"disabled\":[\"off\"]}");
        start();
        assertEquals("othertrue", host.unrestrictNotice(2, "other"));
        assertEquals("offfalse", host.unrestrictNotice(2, "off"));
        assertEquals("missingfalse", host.unrestrictNotice(2, "missing"));
        host.stop();
    }

    @Test
    void staffActionNeedsThePrivilege() throws Exception {
        banchoPlugin("staff", "1.0.0", "1", "r.staffAction(\"vouch\", 4096, () -> true);");
        start();
        assertEquals(java.util.List.of("vouch"), host.staffActions(4096 | 1));
        assertTrue(host.staffActions(1).isEmpty());
        host.stop();
    }

    private Path folder() throws Exception {
        return Files.createDirectories(temp.resolve("plugins"));
    }

    private void start() throws Exception {
        host.start(folder(), key -> null, Map.of());
    }

    private JsonNode status() throws Exception {
        return new ObjectMapper().readTree(folder().resolve("status/bancho.json").toFile());
    }

    private String state(String id) throws Exception {
        return status().path("plugins").path(id).path("state").asText();
    }

    private void banchoPlugin(String id, String version, String api, String body) throws Exception {
        plugin(id, version, api, "demo.Part", Map.of("demo.Part", """
                package demo;
                public class Part implements com.osuserverlist.bjar.plugin.api.BanchoExtension {
                    public void register(com.osuserverlist.bjar.plugin.api.BanchoPluginRegistry r) { %s }
                }""".formatted(body)));
    }

    /** Compiles the sources and packs only the extension class, so the API of another server is missing as in real life. */
    private void plugin(String id, String version, String api, String extension, Map<String, String> sources) throws Exception {
        Path work = Files.createDirectories(temp.resolve("work-" + id));
        java.util.List<String> args = new java.util.ArrayList<>(java.util.List.of(
                "-proc:none", "-cp", System.getProperty("java.class.path"), "-d", work.toString()));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = work.resolve("src").resolve(source.getKey().replace('.', '/') + ".java");
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, args.toArray(String[]::new)));

        Manifest manifest = new Manifest();
        Attributes main = manifest.getMainAttributes();
        main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
        main.putValue("Plugin-Id", id);
        main.putValue("Plugin-Version", version);
        main.putValue("OpenBancho-Api", api);

        try (OutputStream out = Files.newOutputStream(folder().resolve(id + "-" + version + ".jar"));
                JarOutputStream jar = new JarOutputStream(out, manifest)) {
            String entry = extension.replace('.', '/') + ".class";
            jar.putNextEntry(new JarEntry(entry));
            jar.write(Files.readAllBytes(work.resolve(entry)));
            jar.putNextEntry(new JarEntry("META-INF/extensions.idx"));
            jar.write(extension.getBytes());
        }
    }
}
