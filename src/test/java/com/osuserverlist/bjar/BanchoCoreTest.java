package com.osuserverlist.bjar;

import com.osuserverlist.bjar.models.database.BeatmapEntity;
import com.osuserverlist.bjar.models.osu.Privileges;
import com.osuserverlist.bjar.models.essentials.Score;
import com.osuserverlist.bjar.modules.packets.BanchoPacketReader;
import com.osuserverlist.bjar.modules.packets.ClientPacketEngine;
import com.osuserverlist.bjar.modules.util.MevlParser;
import io.github.classgraph.ClassGraph;
import io.github.classgraph.ScanResult;
import io.javalin.http.Handler;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Serializable;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class BanchoCoreTest {

    private static BanchoPacketReader readerForBody(byte[] body) throws Exception {
        BanchoPacketReader reader = new BanchoPacketReader(new byte[0], null);
        var field = BanchoPacketReader.class.getDeclaredField("packetData");
        field.setAccessible(true);
        field.set(reader, new java.io.ByteArrayInputStream(body));
        return reader;
    }

    @Test
    void banchoPacketReaderDecodesStringAndRejectsTruncatedUleb() throws Exception {
        byte[] text = "osu!".getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[2 + text.length];
        body[0] = 0x0B; // string present marker
        body[1] = (byte) text.length;
        System.arraycopy(text, 0, body, 2, text.length);

        BanchoPacketReader reader = readerForBody(body);
        assertEquals("osu!", reader.readString());

        // Truncated ULEB128 (continuation bit set, EOF immediately after)
        BanchoPacketReader truncated = readerForBody(new byte[] { 0x0B, (byte) 0x80 });
        assertThrows(IOException.class, truncated::readString);

        // Length larger than remaining payload
        BanchoPacketReader overflow = readerForBody(new byte[] { 0x0B, 0x10, 'a', 'b' });
        assertThrows(IOException.class, overflow::readString);
    }

    @Test
    void privilegesHasMaskMatchesAnyBitOrZeroMask() {
        int mask = Privileges.SUPPORTER.value | Privileges.ADMINISTRATOR.value;
        assertTrue(Privileges.hasMask(Privileges.SUPPORTER.value, mask));
        assertFalse(Privileges.hasMask(Privileges.MODERATOR.value, mask));
        assertFalse(Privileges.hasMask(0, mask));
        assertTrue(Privileges.hasMask(0, 0));
    }

    @Test
    void mevlParserEvaluatesBitwiseAchievementCondition() {
        String rewritten = MevlParser.PythonMevlRewriter.rewrite("(score.mods & 16) == 16 and score.max_combo >= 100");
        Serializable compiled = org.mvel2.MVEL.compileExpression(rewritten);

        Score hr = new Score();
        hr.setMods(16);
        hr.setMax_combo(150);
        Score nomod = new Score();
        nomod.setMods(0);
        nomod.setMax_combo(150);
        BeatmapEntity map = new BeatmapEntity();

        assertTrue(MevlParser.evaluate(compiled, hr, map));
        assertFalse(MevlParser.evaluate(compiled, nomod, map));
    }

    @Test
    void classGraphDiscoversGroupedHandlersAndSplitMatchPackets() {
        try (ScanResult scan = new ClassGraph()
                .enableClassInfo()
                .enableAnnotationInfo()
                .acceptPackages("com.osuserverlist.bjar.handlers")
                .scan()) {
            var names = scan.getClassesImplementing(Handler.class.getName()).getNames();
            assertTrue(names.contains("com.osuserverlist.bjar.handlers.api.players.PlayerDetailsAPIHandler"));
            assertTrue(names.contains("com.osuserverlist.bjar.handlers.api.rankings.LeaderboardAPIHandler"));
            assertTrue(names.contains("com.osuserverlist.bjar.handlers.osu.scores.OsuSubmitModularHandler"));
            assertTrue(names.contains("com.osuserverlist.bjar.handlers.osu.client.BanchoConnectHandler"));
        }

        try (ScanResult scan = new ClassGraph()
                .enableClassInfo()
                .enableMethodInfo()
                .enableAnnotationInfo()
                .acceptPackages("com.osuserverlist.bjar.packets.client")
                .scan()) {
            var classes = scan.getAllClasses().getNames();
            assertTrue(classes.contains("com.osuserverlist.bjar.packets.client.MatchLobbyPackets"));
            assertTrue(classes.contains("com.osuserverlist.bjar.packets.client.MatchSlotPackets"));
            assertTrue(classes.contains("com.osuserverlist.bjar.packets.client.MatchGameplayPackets"));
            assertFalse(classes.contains("com.osuserverlist.bjar.packets.client.MultiplayerPackets"));
        }
        assertNotNull(ClientPacketEngine.class);
    }
}
