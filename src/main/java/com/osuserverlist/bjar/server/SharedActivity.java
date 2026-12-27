package com.osuserverlist.bjar.server;

import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.models.essentials.Player;
import com.osuserverlist.bjar.modules.datastore.Redis;

/**
 * What a player is doing, in words neither client uses itself. bancho.jar and lazer.jar each keep the activities of their own players
 * in Redis and translate those of the other one.
 *
 * @param kind   one of the constants below; anything else counts as doing nothing
 * @param title  the beatmap as "Artist - Title [Difficulty]"
 * @param mode   0 to 3
 * @param player whose play is being watched
 * @param room   name of the multiplayer room
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public record SharedActivity(String kind, String title, @JsonProperty("beatmap_id") int beatmapId, int mode, String player, String room) {

    public static final String IDLE = "idle";
    /** Appears offline. */
    public static final String HIDDEN = "hidden";
    public static final String PLAYING = "playing";
    public static final String MULTIPLAYING = "multiplaying";
    public static final String WATCHING = "watching";
    public static final String SPECTATING = "spectating";
    public static final String EDITING = "editing";
    public static final String MODDING = "modding";
    public static final String TESTING = "testing";
    public static final String LOBBY = "lobby";
    public static final String ROOM = "room";

    public static final SharedActivity NOTHING = new SharedActivity(IDLE, null, 0, 0, null, null);

    private static final Logger logger = LoggerFactory.getLogger(SharedActivity.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BANCHO = "bjar:activity:bancho";
    private static final String LAZER = "bjar:activity:lazer";

    /** What the player told the server with their last status. */
    public static SharedActivity of(Player player) {
        String kind = switch (player.getAction()) {
            // Playing, submitting the score, paused
            case 2, 9, 10 -> PLAYING;
            case 3 -> EDITING;
            case 4 -> MODDING;
            case 5 -> ROOM;
            case 6 -> player.getSpectating() == null ? WATCHING : SPECTATING;
            case 8 -> TESTING;
            case 11 -> LOBBY;
            case 12 -> MULTIPLAYING;
            default -> IDLE;
        };
        String title = player.getActionText();
        return new SharedActivity(kind, title == null || title.isBlank() ? null : title, Math.max(0, player.getBeatmapId()),
                player.getGameMode() & 3,
                player.getSpectating() == null ? null : player.getSpectating().getUsername(),
                player.getMatch() == null ? null : player.getMatch().getRoomName());
    }

    /** Shows it as the status of the player, the way the stable client describes it. */
    public void applyTo(Player player) {
        int action = switch (kind == null ? IDLE : kind) {
            case PLAYING -> 2;
            case EDITING -> 3;
            case MODDING -> 4;
            case ROOM -> 5;
            case WATCHING, SPECTATING -> 6;
            case TESTING -> 8;
            case LOBBY -> 11;
            case MULTIPLAYING -> 12;
            default -> 0;
        };
        String text = title == null ? "" : title;
        if (action == 6 && this.player != null && !this.player.isBlank()) {
            text = text.isEmpty() ? this.player : this.player + " play " + text;
        } else if (action == 5 && text.isEmpty() && room != null) {
            text = room;
        }
        byte shownMode = (byte) (mode & 3);
        player.setAction((byte) action);
        player.setActionText(text);
        player.setBeatmapId(Math.max(0, beatmapId));
        player.setGameMode(shownMode);
        player.setRealGameMode(shownMode);
    }

    static SharedActivity parse(String json) {
        try {
            return JSON.readValue(json, SharedActivity.class);
        } catch (JsonProcessingException e) {
            return NOTHING;
        }
    }

    String toJson() {
        try {
            return JSON.writeValueAsString(this);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void publish(Player player) {
        if (player.isBot() || player.isTourneyClient() || player.isRestricted()) {
            return;
        }
        try {
            Redis.getClient().hset(BANCHO, String.valueOf(player.getId()), of(player).toJson());
        } catch (RuntimeException e) {
            logger.debug("Could not share the activity of <{}>: {}", player.getId(), e.getMessage());
        }
    }

    public static void forget(int userId) {
        try {
            Redis.getClient().hdel(BANCHO, String.valueOf(userId));
        } catch (RuntimeException e) {
            logger.debug("Could not clear the activity of <{}>: {}", userId, e.getMessage());
        }
    }

    /** Nobody is online right after a start. */
    public static void forgetAll() {
        try {
            Redis.getClient().del(BANCHO);
        } catch (RuntimeException e) {
            logger.debug("Could not clear the activities: {}", e.getMessage());
        }
    }

    /** By player. Who is missing does nothing in particular. */
    static Map<Integer, SharedActivity> ofLazer() {
        Map<Integer, SharedActivity> activities = new HashMap<>();
        Redis.getClient().hgetAll(LAZER).forEach((id, json) -> {
            try {
                activities.put(Integer.parseInt(id), parse(json));
            } catch (NumberFormatException e) {
                logger.debug("Not a player: {}", id);
            }
        });
        return activities;
    }
}
