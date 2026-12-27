package com.osuserverlist.bjar.modules.osu;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Keeps out stable clients that are far behind the newest osu!, when the staff panel says so. By default every version may log in. */
public final class ClientVersions {

    private static final Logger logger = LoggerFactory.getLogger(ClientVersions.class);

    /** Where the game itself looks for updates. The list of versions on osu.ppy.sh cannot be read by servers. */
    private static final URI UPDATES = URI.create("https://osu.ppy.sh/web/check-updates.php?action=check&stream=stable40");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private static final String TOO_OLD = "Your osu! is too old for this server. Start it once without -devserver, so that it can update, and try again.";
    private static final String UNKNOWN = "This server does not know your osu! version. Install osu! from osu.ppy.sh and try again.";

    private static volatile int maxAgeDays;

    /** Null until osu! was asked for the first time; every osu! gets in until then. */
    private static volatile LocalDate newest;

    private ClientVersions() {
    }

    /** @param days how much older than the newest build a client may be; 0 lets in every client */
    public static void allow(int days) {
        maxAgeDays = days;
        if (days > 0 && newest == null) {
            Thread.startVirtualThread(ClientVersions::refresh);
        }
    }

    /** Why this client may not log in, for its player, or null when it may. */
    public static String refusal(String version) {
        return refusal(version, newest, maxAgeDays);
    }

    static String refusal(String version, LocalDate newest, int maxAgeDays) {
        if (maxAgeDays <= 0) {
            return null;
        }
        LocalDate built = built(version);
        if (built == null) {
            return UNKNOWN;
        }
        return newest != null && built.isBefore(newest.minusDays(maxAgeDays)) ? TOO_OLD : null;
    }

    /** The day a client was built, or null when it is not a version of osu!. */
    private static LocalDate built(String version) {
        try {
            OsuVersionParser.OsuVersion parsed = OsuVersionParser.parse(version);
            return parsed == null ? null : parsed.getDate();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Asks osu! for the newest build. Without an answer the last one stays. */
    public static void refresh() {
        if (maxAgeDays <= 0) {
            return;
        }
        try {
            HttpResponse<String> answer = HTTP.send(HttpRequest.newBuilder(UPDATES).timeout(Duration.ofSeconds(15)).build(),
                    HttpResponse.BodyHandlers.ofString());
            LocalDate found = answer.statusCode() == 200 ? newestIn(answer.body()) : null;
            if (found == null) {
                logger.warn("osu! did not say which version is the newest (status {})", answer.statusCode());
            } else if (!found.equals(newest)) {
                newest = found;
                logger.info("The newest osu! is from {}", found);
            }
        } catch (IOException e) {
            logger.warn("osu! could not be asked for the newest version: {}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static LocalDate newestIn(String json) throws IOException {
        for (JsonNode file : new ObjectMapper().readTree(json)) {
            String time = file.path("timestamp").asText();
            if (file.path("filename").asText().equals("osu!.exe") && time.matches("\\d{4}-\\d\\d-\\d\\d.*")) {
                return LocalDate.parse(time.substring(0, 10));
            }
        }
        return null;
    }
}
