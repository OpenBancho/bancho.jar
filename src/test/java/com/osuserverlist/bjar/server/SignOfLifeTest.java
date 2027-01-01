package com.osuserverlist.bjar.server;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.osuserverlist.bjar.models.essentials.Player;

class SignOfLifeTest {
    @Test
    void whoAsksForALeaderboardIsStillHere() {
        PlayerManager players = new PlayerManager();
        Player player = new Player(5, false, "x");
        player.setTourneyClient(true); // the others are written to Redis
        player.setApiIdent("Some Player|hash");
        players.add(player);
        player.setLastPing(1);

        assertNull(players.getByApiIdent("some_player|wrong"));
        assertTrue(player.getLastPing() == 1);
        assertSame(player, players.getByApiIdent("Some Player|hash"));
        assertTrue(player.getLastPing() > 1);
    }
}
