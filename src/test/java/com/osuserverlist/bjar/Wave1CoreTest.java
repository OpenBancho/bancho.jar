package com.osuserverlist.bjar;

import com.fasterxml.jackson.databind.JsonNode;
import com.osuserverlist.bjar.handlers.api.me.ReportHandler;
import com.osuserverlist.bjar.models.api.ApiPagination;
import com.osuserverlist.bjar.models.essentials.Channel;
import com.osuserverlist.bjar.models.essentials.ModeStats;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.models.essentials.Score;
import com.osuserverlist.bjar.modules.account.RegistrationService;
import com.osuserverlist.bjar.modules.calculations.AccuracyCalculator;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;
import com.osuserverlist.bjar.modules.packets.BanchoPacketWriter;
import com.osuserverlist.bjar.modules.packets.ServerPacketEngine.ServerPackets;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.packets.server.ChatServerPackets.SendMessagePacket;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserQuitHandler;
import com.osuserverlist.bjar.packets.server.UserServerPackets.UserQuitPacket;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Wave1CoreTest {

    @Test
    void accuracyCalculatorHandlesAllFourBaseModesAndRelaxOffset() {
        // Zero hits -> 0.0
        Score empty = new Score();
        empty.setMode(0);
        assertEquals(0.0, AccuracyCalculator.calculateAccuracy(empty), 1e-9);

        // osu!standard (mode 0 and RX 4)
        Score std = new Score();
        std.setMode(0);
        std.setN300(8);
        std.setN100(1);
        std.setN50(1);
        std.setNmiss(0);
        assertEquals((8 * 300.0 + 100.0 + 50.0) / (10 * 300.0), AccuracyCalculator.calculateAccuracy(std), 1e-9);
        std.setMode(4);
        assertEquals((8 * 300.0 + 100.0 + 50.0) / (10 * 300.0), AccuracyCalculator.calculateAccuracy(std), 1e-9);

        // taiko (mode 1): n50/ngeki/nkatu ignored
        Score taiko = new Score();
        taiko.setMode(1);
        taiko.setN300(7);
        taiko.setN100(2);
        taiko.setNmiss(1);
        assertEquals((7 + 1.0) / 10.0, AccuracyCalculator.calculateAccuracy(taiko), 1e-9);

        // catch (mode 2)
        Score ctb = new Score();
        ctb.setMode(2);
        ctb.setN300(10);
        ctb.setN100(5);
        ctb.setN50(3);
        ctb.setNkatu(1);
        ctb.setNmiss(1);
        assertEquals(18.0 / 20.0, AccuracyCalculator.calculateAccuracy(ctb), 1e-9);

        // mania (mode 3)
        Score mania = new Score();
        mania.setMode(3);
        mania.setN300(2);
        mania.setNgeki(2);
        mania.setNkatu(1);
        mania.setN100(1);
        mania.setN50(1);
        mania.setNmiss(1);
        double expectedMania = (300.0 * 4 + 200.0 + 100.0 + 50.0) / (300.0 * 8);
        assertEquals(expectedMania, AccuracyCalculator.calculateAccuracy(mania), 1e-9);
    }

    @Test
    void modeStatsTracksTotalHitsWithoutMissesAndUpdatesPbAccounting() {
        ModeStats stats = new ModeStats();
        stats.setMode(0);
        stats.setSCount(0);

        Score stdPlay = new Score();
        stdPlay.setMode(0);
        stdPlay.setScore(500_000L);
        stdPlay.setN300(100);
        stdPlay.setN100(10);
        stdPlay.setN50(5);
        stdPlay.setNgeki(20);
        stdPlay.setNkatu(5);
        stdPlay.setNmiss(3);
        stdPlay.setPassed(true);
        stdPlay.setGrade("S");
        stdPlay.setAccuracy(0.92);
        stdPlay.setTimeElapsed(120_000);

        stats.addScore(stdPlay);
        // No misses, no geki/katu for non-mania, no accuracy/grade mutation in addScore
        assertEquals(115, stats.getTotalHits());
        assertEquals(0.0f, stats.getAccuracy(), 1e-6);
        assertEquals(0, stats.getSCount());
        assertEquals(0L, stats.getRankedScore());

        // Mania includes geki + katu, still excludes misses
        Score maniaPlay = new Score();
        maniaPlay.setMode(3);
        maniaPlay.setN300(10);
        maniaPlay.setN100(2);
        maniaPlay.setN50(1);
        maniaPlay.setNgeki(30);
        maniaPlay.setNkatu(7);
        maniaPlay.setNmiss(9);
        stats.addScore(maniaPlay);
        assertEquals(115 + 50, stats.getTotalHits());

        // First PB: adds full score, sets weighted pp & acc, bumps S
        stats.applyPersonalBest(stdPlay, 0L, null, 345.6, 0.965);
        assertEquals(500_000L, stats.getRankedScore());
        assertEquals(346, stats.getPp());
        assertEquals(0.965f, stats.getAccuracy(), 1e-5);
        assertEquals(1, stats.getSCount());

        // Replace S PB with X PB: delta ranked score, decrements S, increments X
        Score better = new Score();
        better.setScore(800_000L);
        better.setGrade("X");
        stats.applyPersonalBest(better, 500_000L, "S", 400.2, 0.985);
        assertEquals(800_000L, stats.getRankedScore());
        assertEquals(400, stats.getPp());
        assertEquals(0, stats.getSCount());
        assertEquals(1, stats.getXCount());

        // More pp with a lower score: the ranked score goes down, but a grade count never below 0
        Score worseDelta = new Score();
        worseDelta.setScore(700_000L);
        worseDelta.setGrade("A");
        stats.applyPersonalBest(worseDelta, 800_000L, "SH", 400.2, 0.985);
        assertEquals(700_000L, stats.getRankedScore());
        assertEquals(0, stats.getShCount());
        assertEquals(1, stats.getACount());
    }

    @Test
    void buildScoreWebStringOutputsSecondsAndSubmittedFlag() {
        Score s = new Score();
        s.setId(99L);
        s.setUsername("peppy");
        s.setScore(123456L);
        s.setMax_combo(250);
        s.setN50(1);
        s.setN100(2);
        s.setN300(300);
        s.setNmiss(0);
        s.setNkatu(3);
        s.setNgeki(4);
        s.setPerfect(true);
        s.setMods(8);
        s.setPlayerId(42);
        s.setRank(1);
        s.setPlaytime(1_700_000_123_456L);

        String line = Score.buildScoreWebString(s, 777L, 0);
        assertEquals("\n777|peppy|123456|250|1|2|300|0|3|4|1|8|42|1|1700000123|0", line);
    }

    @Test
    void userLogoutPacketHasFiveBytePayload() {
        BanchoPacketWriter writer = new BanchoPacketWriter();
        new UserQuitHandler().write(new UserQuitPacket(0x01020304), writer, null);
        byte[] bytes = writer.getPackets();

        // 7-byte header (2 id + 1 compression + 4 length) + 5-byte payload
        assertEquals(12, bytes.length);
        int id = (bytes[0] & 0xFF) | ((bytes[1] & 0xFF) << 8);
        assertEquals(ServerPackets.USER_LOGOUT.value, id);
        int payloadLen = (bytes[3] & 0xFF)
                | ((bytes[4] & 0xFF) << 8)
                | ((bytes[5] & 0xFF) << 16)
                | ((bytes[6] & 0xFF) << 24);
        assertEquals(5, payloadLen);
        assertEquals(0, bytes[11]); // quit state byte
    }

    @Test
    void crossServerBridgeEncodesEventsAndIgnoresOwnChatSource() {
        JsonNode status = CrossServerBridge.parseEvent(CrossServerBridge.encodeBeatmapStatus("abc", 123L));
        assertEquals("beatmap_status", status.get("type").asText());
        assertEquals("abc", status.get("md5").asText());
        assertEquals(123L, status.get("set_id").asLong());

        JsonNode restrict = CrossServerBridge.parseEvent(CrossServerBridge.encodeUserRestrict(5));
        assertEquals("user_restrict", restrict.get("type").asText());
        assertEquals(5, restrict.get("user_id").asInt());

        JsonNode silence = CrossServerBridge.parseEvent(CrossServerBridge.encodeUserSilence(5, 1700000000));
        assertEquals("user_silence", silence.get("type").asText());
        assertEquals(1700000000, silence.get("until").asInt());

        JsonNode alert = CrossServerBridge.parseEvent(CrossServerBridge.encodeServerAlert("hello"));
        assertEquals("server_alert", alert.get("type").asText());
        assertEquals("hello", alert.get("message").asText());

        String ownChatJson = CrossServerBridge.encodeChatMessage("#osu", 10, "Alice", "hi");
        JsonNode ownChat = CrossServerBridge.parseEvent(ownChatJson);
        assertEquals("chat_message", ownChat.get("type").asText());
        assertEquals("bancho", ownChat.get("source").asText());
        assertEquals("#osu", ownChat.get("channel").asText());

        // Verify handleEvent ignores own source and forwards external source
        Server server = new Server();
        Channel osu = Channel.builder().id("#osu").name("#osu").alias("#osu").visible(true).build();
        Player listener = new Player(20, false, "tok");
        osu.getPlayers().add(listener);
        server.channelManager.add(osu);

        CrossServerBridge.handleEvent(server, ownChatJson);
        assertTrue(listener.getPacketStack().isEmpty());

        String lazerChat = """
                {"type":"chat_message","source":"lazer","channel":"#osu","user_id":10,"username":"Alice","message":"hi from lazer"}
                """;
        CrossServerBridge.handleEvent(server, lazerChat);
        assertEquals(1, listener.getPacketStack().size());
        assertInstanceOf(SendMessagePacket.class, listener.getPacketStack().poll());
    }

    @Test
    void reportReasonValidationEnforcesBounds() {
        assertNull(ReportHandler.validateReason(null));
        assertNull(ReportHandler.validateReason(""));
        assertNull(ReportHandler.validateReason("  ab  "));
        assertEquals("abc", ReportHandler.validateReason("  abc  "));
        assertEquals("x".repeat(512), ReportHandler.validateReason("x".repeat(512)));
        assertNull(ReportHandler.validateReason("x".repeat(513)));
    }

    @Test
    void modeSevenIsSeededAndRecalculated() {
        int[] expected = { 0, 1, 2, 3, 4, 5, 6, 7, 8 };
        assertArrayEquals(expected, RegistrationService.GAME_MODES_TO_SEED);
        assertEquals(expected.length, AdminActions.MODE_COUNT);
    }

    @Test
    void apiPaginationFilterHelpersParseCountryAndBoolFlags() {
        assertEquals("us", ApiPagination.parseCountry("US"));
        assertEquals("de", ApiPagination.parseCountry(" de "));
        assertNull(ApiPagination.parseCountry("USA"));
        assertNull(ApiPagination.parseCountry("12"));
        assertNull(ApiPagination.parseCountry(""));
        assertNull(ApiPagination.parseCountry(null));

        assertEquals(Boolean.TRUE, ApiPagination.parseBoolFlag("1"));
        assertEquals(Boolean.TRUE, ApiPagination.parseBoolFlag("TRUE"));
        assertEquals(Boolean.FALSE, ApiPagination.parseBoolFlag("0"));
        assertEquals(Boolean.FALSE, ApiPagination.parseBoolFlag(" false "));
        assertNull(ApiPagination.parseBoolFlag("yes"));
        assertNull(ApiPagination.parseBoolFlag(null));
    }
}
