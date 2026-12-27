package com.osuserverlist.bjar.modules.admin;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.Server;
import com.osuserverlist.bjar.Server.ServerConfig;
import com.osuserverlist.bjar.models.ConfigModels.PresenceConfiguration;
import com.osuserverlist.bjar.models.ConfigModels.PresenceConfiguration.PresenceInfo;
import com.osuserverlist.bjar.models.ConfigModels.ServerConfiguration;
import com.osuserverlist.bjar.models.ConfigModels.ServerConfiguration.Lazer;
import com.osuserverlist.bjar.models.ConfigModels.ServerConfiguration.Stable;
import com.osuserverlist.bjar.modules.osu.ClientVersions;

import io.ebean.DB;
import io.ebean.SqlRow;

/** The settings of server.toml and the changeable part of .env, changed in the staff panel and kept in the database where lazer.jar finds them too. */
public final class ServerSettings {

    private static final Logger logger = LoggerFactory.getLogger(ServerSettings.class);

    private static final int MAX_NAME = 40;
    private static final int MAX_ADDRESS = 300;
    private static final int MAX_MESSAGE = 500;
    private static final int MAX_BACKGROUNDS = 20;
    private static final int MAX_STATUSES = 30;
    private static final int MAX_STATUS = 80;

    /** Goes into a packet that separates with | and into style sheets. */
    private static final Pattern ADDRESS = Pattern.compile("https?://[^\\s|\"'()<>\\\\]+");

    private static final ObjectMapper MAPPER = new ObjectMapper().setDefaultMergeable(true);

    static {
        // A new list replaces the old one.
        MAPPER.configOverride(List.class).setMergeable(false);
    }

    private ServerSettings() {
    }

    /** What is wrong with a setting, in words for whoever tried to save it. */
    public static final class Invalid extends Exception {
        Invalid(String message) {
            super(message);
        }
    }

    /** Fills in what .env and presence.toml say, puts the saved settings on top and starts using them. */
    public static void start(Server server) {
        ServerConfig env = server.enviromentConfig;
        Stable stable = new Stable();
        stable.setRegistration(env.isIngameRegistrationEnabled());
        stable.setHelpByMessage(env.isOnlySendHelpDm());
        stable.setIrc(env.isIrcEnabled());
        stable.setDirectSearch(Objects.requireNonNullElse(env.getSearchEndpoint(), ""));
        stable.setDirectDownload(Objects.requireNonNullElse(env.getDlEndpoint(), ""));
        stable.setSupporterDirect(env.isDonorOnlyDirect());
        stable.setBeatmapSubmission(env.isBssEnabled());
        stable.setMaxPendingSets(env.getBssMaxPendingSets());
        stable.setMaxUploadMb(env.getBssMaxUploadSizeMb());

        server.config.setStable(stable);
        server.config.setLazer(new Lazer());
        server.config.setBotStatuses(PresenceConfiguration.load().getPresenceInfos());
        server.config = load(server.config);
        apply(server);
    }

    /** The rest of the server asks the environment for these, at the moment it needs them. */
    private static void apply(Server server) {
        ServerConfig env = server.enviromentConfig;
        Stable stable = server.config.getStable();
        env.setIngameRegistrationEnabled(stable.isRegistration());
        env.setOnlySendHelpDm(stable.isHelpByMessage());
        env.setIrcEnabled(stable.isIrc());
        env.setSearchEndpoint(stable.getDirectSearch());
        env.setDlEndpoint(stable.getDirectDownload());
        env.setDonorOnlyDirect(stable.isSupporterDirect());
        env.setBssEnabled(stable.isBeatmapSubmission());
        env.setBssMaxPendingSets(stable.getMaxPendingSets());
        env.setBssMaxUploadSizeMb(stable.getMaxUploadMb());
        ClientVersions.allow(stable.getMaxClientAgeDays());
    }

    /** @return the saved settings on top of {@code defaults}, or just those when nothing (readable) was saved */
    public static ServerConfiguration load(ServerConfiguration defaults) {
        try {
            SqlRow row = DB.sqlQuery("SELECT `value` FROM `server_settings` WHERE `name` = 'game'").findOne();
            return row == null ? defaults : merge(defaults, MAPPER.readTree(row.getString("value")), false);
        } catch (Exception e) {
            logger.error("The saved server settings could not be read, using server.toml", e);
            return defaults;
        }
    }

    /** Changes the fields that are in {@code changes} and keeps the others. */
    public static synchronized void save(int actorId, JsonNode changes) throws Invalid {
        ServerConfiguration next = merge(App.server.config, changes, true);
        validate(next);

        DB.sqlUpdate("REPLACE INTO `server_settings` (`name`, `value`) VALUES ('game', :value)")
                .setParameter("value", MAPPER.valueToTree(next).toString())
                .execute();
        App.server.config = next;
        apply(App.server);
        App.server.updateIrc();

        List<String> names = new ArrayList<>();
        changes.fieldNames().forEachRemaining(names::add);
        AdminActions.logSettings(actorId, "Changed the server settings: " + String.join(", ", names));
    }

    static ServerConfiguration merge(ServerConfiguration base, JsonNode changes, boolean strict) throws Invalid {
        if (!changes.isObject() || hasNull(changes)) {
            throw new Invalid("The settings are not in the expected form.");
        }
        try {
            ServerConfiguration copy = MAPPER.treeToValue(MAPPER.valueToTree(base), ServerConfiguration.class);
            ObjectReader reader = MAPPER.readerForUpdating(copy);
            return (strict ? reader.with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    : reader.without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).readValue(changes);
        } catch (IOException e) {
            throw new Invalid("The settings are not in the expected form.");
        }
    }

    static void validate(ServerConfiguration settings) throws Invalid {
        String name = settings.getServerName().strip();
        settings.setServerName(name);
        if (name.isEmpty() || name.length() > MAX_NAME || hasControls(name)) {
            throw new Invalid("The server name needs 1 to " + MAX_NAME + " characters.");
        }
        address("The default profile banner", settings.getProfileBanner());
        address("The menu picture", settings.getMenuIcon().getImageUrl());
        address("The link of the menu picture", settings.getMenuIcon().getOutlink());

        if (settings.getSeasonalBackgrounds().size() > MAX_BACKGROUNDS) {
            throw new Invalid("At most " + MAX_BACKGROUNDS + " menu backgrounds are possible.");
        }
        for (String background : settings.getSeasonalBackgrounds()) {
            if (background.isEmpty()) {
                throw new Invalid("A menu background has no address.");
            }
            address("A menu background", background);
        }

        String bot = settings.getWelcomeMessage().getBotMessage();
        String notification = settings.getWelcomeMessage().getNotificationMessage();
        if (bot.length() > MAX_MESSAGE || notification.length() > MAX_MESSAGE) {
            throw new Invalid("A welcome message can have at most " + MAX_MESSAGE + " characters.");
        }
        if (hasControls(bot) || hasControls(notification.replace("\n", ""))) {
            throw new Invalid("A welcome message holds characters the game cannot show.");
        }

        if (settings.getScoreRestoreDays() < 1 || settings.getScoreRestoreDays() > 3650) {
            throw new Invalid("Removed scores can be kept for 1 to 3650 days.");
        }

        if (settings.getStable() != null) {
            validate(settings.getStable());
        }
        if (settings.getLazer() != null) {
            validate(settings.getLazer());
        }
        if (settings.getBotStatuses() != null) {
            validate(settings.getBotStatuses());
        }
    }

    private static void validate(Stable stable) throws Invalid {
        address("The osu!direct search", stable.getDirectSearch());
        address("The osu!direct download", stable.getDirectDownload());
        if (stable.getMaxPendingSets() < 0 || stable.getMaxPendingSets() > 1000) {
            throw new Invalid("A mapper can have 0 to 1000 pending beatmaps.");
        }
        if (stable.getMaxUploadMb() < 1 || stable.getMaxUploadMb() > 500) {
            throw new Invalid("A beatmap upload can have 1 to 500 MB.");
        }
        if (stable.getMaxClientAgeDays() < 0 || stable.getMaxClientAgeDays() > 3650) {
            throw new Invalid("osu! can be 1 to 3650 days behind its newest version.");
        }
    }

    private static void validate(Lazer lazer) throws Invalid {
        address("The beatmap search of osu!lazer", lazer.getDirectSearch());
        address("The beatmap download of osu!lazer", lazer.getDirectDownload());
        if (!List.of("", "strict", "nonstrict").contains(lazer.getClientMode())) {
            throw new Invalid("There is no such client mode.");
        }
    }

    private static void validate(List<PresenceInfo> statuses) throws Invalid {
        if (statuses.size() > MAX_STATUSES) {
            throw new Invalid("The bot can have at most " + MAX_STATUSES + " status texts.");
        }
        for (PresenceInfo status : statuses) {
            String text = status.getDetails();
            if (status.getActionStatus() == null || text == null || text.isBlank() || text.length() > MAX_STATUS
                    || hasControls(text)) {
                throw new Invalid("A status text of the bot needs 1 to " + MAX_STATUS + " characters.");
            }
        }
    }

    private static void address(String what, String value) throws Invalid {
        if (!value.isEmpty() && (value.length() > MAX_ADDRESS || !ADDRESS.matcher(value).matches())) {
            throw new Invalid(what + " must be an address that starts with https:// or http://.");
        }
    }

    private static boolean hasNull(JsonNode node) {
        for (JsonNode child : node) {
            if (child.isNull() || hasNull(child)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasControls(String text) {
        return text.chars().anyMatch(Character::isISOControl);
    }
}
