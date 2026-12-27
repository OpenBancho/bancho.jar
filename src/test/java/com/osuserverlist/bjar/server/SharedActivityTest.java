package com.osuserverlist.bjar.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.essentials.Player;

class SharedActivityTest {
    @Test
    void aPlayInLazerLooksLikeOneHere() {
        Player player = new Player(5, false, "x");
        SharedActivity.parse("{\"kind\":\"playing\",\"title\":\"A - B [C]\",\"beatmap_id\":75,\"mode\":3}").applyTo(player);
        assertEquals(2, player.getAction());
        assertEquals("A - B [C]", player.getActionText());
        assertEquals(75, player.getBeatmapId());
        assertEquals(3, player.getGameMode());
        assertEquals(new SharedActivity("playing", "A - B [C]", 75, 3, null, null), SharedActivity.parse(SharedActivity.of(player).toJson()));
    }

    @Test
    void whoSpectatesIsShownWithThePlayer() {
        Player player = new Player(5, false, "x");
        SharedActivity.parse("{\"kind\":\"spectating\",\"title\":\"A - B [C]\",\"beatmap_id\":75,\"mode\":0,\"player\":\"peppy\"}").applyTo(player);
        assertEquals(6, player.getAction());
        assertEquals("peppy play A - B [C]", player.getActionText());
    }

    @Test
    void whatIsUnknownCountsAsIdle() {
        Player player = new Player(5, false, "x");
        SharedActivity.parse("broken").applyTo(player);
        assertEquals(0, player.getAction());
        SharedActivity.parse("{\"kind\":\"dancing\",\"title\":null}").applyTo(player);
        assertEquals(0, player.getAction());
        assertEquals("", player.getActionText());
    }
}
