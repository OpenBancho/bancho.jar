package com.osuserverlist.bjar.modules.calculations;

import com.osuserverlist.shared.pp.PpSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.modules.admin.AdminActions;
import com.osuserverlist.bjar.modules.datastore.CrossServerBridge;

import io.ebean.DB;
import io.ebean.SqlRow;

/**
 * Which pp system is active. It starts with {@code PP_CALCULATOR} of .env; what staff choose on the page Performance wins. The answer is
 * always in the table {@code server_settings}, because lazer.jar reads it there.
 */
public final class PpSettings {

    private static final Logger logger = LoggerFactory.getLogger(PpSettings.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * @param system   the active system
     * @param chosen   whether staff chose it; otherwise .env decides again at the next start
     * @param scoresOf the system every score was last calculated with
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Saved(String system, boolean chosen, String scoresOf) {
    }

    private static volatile Saved saved;

    private PpSettings() {
    }

    /** Takes the system of .env and puts the chosen one on top. */
    public static synchronized void start(Performance performance, String provider) {
        performance.loadCalculatorFromString(provider);
        Saved old = read();

        if (old != null && old.chosen()) {
            PpSystem chosen = PpSystem.byId(old.system());
            if (chosen != null && performance.offers(chosen)) {
                performance.use(chosen);
            } else {
                logger.warn("The pp system <{}> cannot run here, using <{}>", old.system(), performance.system().label());
            }
        }
        PpSystem active = performance.system();
        // The scores of a server that had no such setting come from the system in its .env, that is all there was.
        write(new Saved(active.id, old != null && old.chosen(), old == null ? active.id : old.scoresOf()));

        logger.info("pp is calculated with <{}>", active.label());
        if (active.forMode(0) != active && active != PpSystem.WEB_SERVICE) {
            logger.warn("<{}> has no build for this computer, <{}> is used instead", active.label(), active.forMode(0).label());
        }
    }

    public static synchronized void choose(int actorId, PpSystem next) {
        Performance performance = App.server.performance;
        PpSystem before = performance.system();
        performance.use(next);
        write(new Saved(next.id, true, saved.scoresOf()));
        CrossServerBridge.publishPpSystem(next.id);
        if (before != next) {
            AdminActions.logSettings(actorId, "Changed the pp system from " + before.label() + " to " + next.label());
        }
    }

    /** After every score was calculated again. */
    public static synchronized void scoresAreOf(PpSystem system) {
        write(new Saved(saved.system(), saved.chosen(), system.id));
    }

    public static String scoresOf() {
        return saved == null ? "" : saved.scoresOf();
    }

    private static Saved read() {
        try {
            SqlRow row = DB.sqlQuery("SELECT `value` FROM `server_settings` WHERE `name` = 'performance'").findOne();
            return row == null ? null : MAPPER.readValue(row.getString("value"), Saved.class);
        } catch (Exception e) {
            logger.error("The saved pp system could not be read, using .env", e);
            return null;
        }
    }

    private static void write(Saved next) {
        saved = next;
        DB.sqlUpdate("REPLACE INTO `server_settings` (`name`, `value`) VALUES ('performance', :value)")
                .setParameter("value", MAPPER.valueToTree(next).toString()).execute();
    }
}
