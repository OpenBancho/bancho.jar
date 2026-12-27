package com.osuserverlist.bjar.modules.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.models.ConfigModels.ServerConfiguration;

class ServerSettingsTest {

    private static ServerConfiguration merge(String json, boolean strict) throws Exception {
        return ServerSettings.merge(new ServerConfiguration(), new ObjectMapper().readTree(json), strict);
    }

    private static void refused(String json) {
        assertThrows(ServerSettings.Invalid.class, () -> ServerSettings.validate(merge(json, true)), json);
    }

    @Test
    void onlyWhatWasSentChanges() throws Exception {
        ServerConfiguration changed = merge("""
                {"serverName":" Night Owls ","menuIcon":{"imageUrl":"https://example.com/m.png"},
                 "seasonalBackgrounds":["https://example.com/1.jpg"],"welcomeMessage":{"botEnabled":false}}""", true);
        ServerSettings.validate(changed);
        assertEquals("Night Owls", changed.getServerName());
        assertEquals("https://example.com/m.png", changed.getMenuIcon().getImageUrl());
        assertEquals("", changed.getMenuIcon().getOutlink());
        assertEquals(List.of("https://example.com/1.jpg"), changed.getSeasonalBackgrounds());
        assertFalse(changed.getWelcomeMessage().isBotEnabled());
        assertTrue(changed.getWelcomeMessage().isNotificationEnabled());
        assertEquals("bancho.jar", new ServerConfiguration().getServerName());
    }

    @Test
    void wrongValuesAreRefused() {
        refused("{\"serverName\":\" \"}");
        refused("{\"serverName\":null}");
        refused("{\"serverName\":\"" + "a".repeat(41) + "\"}");
        refused("{\"unknown\":1}");
        refused("[]");
        refused("{\"menuIcon\":{\"imageUrl\":\"https://example.com/a|b.png\"}}");
        refused("{\"menuIcon\":{\"outlink\":\"javascript:alert(1)\"}}");
        refused("{\"profileBanner\":\"https://example.com/a')b\"}");
        refused("{\"seasonalBackgrounds\":[\"\"]}");
        refused("{\"seasonalBackgrounds\":[null]}");
        refused("{\"welcomeMessage\":null}");
        refused("{\"welcomeMessage\":{\"botMessage\":\"a\\nb\"}}");
        refused("{\"stable\":{\"directSearch\":\"file:///etc/passwd\"}}");
        refused("{\"both\":{\"maxUploadMb\":0}}");
        refused("{\"both\":{\"maxPendingSets\":-1}}");
        refused("{\"stable\":{\"maxClientAgeDays\":-1}}");
        refused("{\"scoreRestoreDays\":0}");
        refused("{\"scoreRestoreDays\":3651}");
        refused("{\"stable\":{\"port\":1}}");
        refused("{\"lazer\":{\"clientMode\":\"off\"}}");
        refused("{\"botStatuses\":[{\"actionStatus\":\"EDITING\",\"details\":\" \"}]}");
        refused("{\"botStatuses\":[{\"actionStatus\":\"DANCING\",\"details\":\"x\"}]}");
        refused("{\"botStatuses\":[{\"details\":\"x\"}]}");
    }

    @Test
    void theServersBehaviourCanBeChanged() throws Exception {
        ServerConfiguration base = new ServerConfiguration();
        base.setStable(new ServerConfiguration.Stable());
        base.setBoth(new ServerConfiguration.Shared());
        base.getBoth().setRegistration(true);
        base.getStable().setDirectSearch("https://example.com/search");

        ServerConfiguration changed = ServerSettings.merge(base, new ObjectMapper().readTree("""
                {"both":{"maxPendingSets":3},"stable":{"irc":true},"lazer":{"clientMode":"strict"},
                 "botStatuses":[{"actionStatus":"WATCHING","details":"the stars"}]}"""), true);
        ServerSettings.validate(changed);
        assertTrue(changed.getBoth().isRegistration());
        assertTrue(changed.getStable().isIrc());
        assertEquals("https://example.com/search", changed.getStable().getDirectSearch());
        assertEquals(3, changed.getBoth().getMaxPendingSets());
        assertEquals("strict", changed.getLazer().getClientMode());
        assertEquals("the stars", changed.getBotStatuses().get(0).getDetails());
        assertFalse(base.getStable().isIrc());
    }

    @Test
    void whatWasSavedForStableAloneMovesToBoth() throws Exception {
        var saved = new ObjectMapper().readTree("""
                {"stable":{"registration":true,"irc":true,"directDownload":"https://a.example/d","supporterDirect":true,"maxPendingSets":3},
                 "lazer":{"clientMode":"strict","directDownload":"https://b.example/d"}}""");
        ServerConfiguration base = new ServerConfiguration();
        base.setBoth(new ServerConfiguration.Shared());
        base.getBoth().setMaxUploadMb(50);

        assertTrue(ServerSettings.moveShared(saved));
        ServerConfiguration settings = ServerSettings.merge(base, saved, false);
        assertTrue(settings.getBoth().isRegistration());
        assertTrue(settings.getBoth().isSupporterDirect());
        assertEquals("https://a.example/d", settings.getBoth().getDirectDownload());
        assertEquals(3, settings.getBoth().getMaxPendingSets());
        assertEquals(50, settings.getBoth().getMaxUploadMb());
        assertTrue(settings.getStable().isIrc());
        assertEquals("strict", settings.getLazer().getClientMode());
        assertFalse(ServerSettings.moveShared(saved));
    }

    /** A newer version may have saved a setting this one does not know. */
    @Test
    void savedSettingsMayHoldMore() throws Exception {
        assertEquals("x", merge("{\"serverName\":\"x\",\"later\":{}}", false).getServerName());
    }
}
