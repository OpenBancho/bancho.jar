package com.osuserverlist.bjar.modules.account;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.osuserverlist.bjar.App;
import com.osuserverlist.bjar.modules.admin.AdminActions;

import io.ebean.DB;
import io.ebean.SqlRow;

/**
 * The mail server. It starts with the {@code SMTP_*} values of .env; what is saved in the staff panel wins. Nothing needs it: without
 * one no mails are sent, new accounts do not confirm their address and staff hand out password links.
 *
 * @param security {@code ssl}, {@code starttls}, {@code none} or empty for the usual one of the port
 */
public record MailSettings(boolean enabled, String host, int port, String user, String password, String from, String security) {

    private static final Logger logger = LoggerFactory.getLogger(MailSettings.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final int DEFAULT_PORT = 587;
    private static final int MAX_LENGTH = 300;
    private static final Pattern HOST = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9._-]{0,251}[A-Za-z0-9])?");
    private static final Pattern ADDRESS = Pattern.compile("[^\\s<>@,;:\"\\\\]+@[^\\s<>@,;:\"\\\\]+");

    private static volatile MailSettings current = fromEnvironment();

    /** What is wrong with the settings, in words for whoever entered them. */
    public static final class Invalid extends Exception {
        Invalid(String message) {
            super(message);
        }
    }

    public static MailSettings current() {
        return current;
    }

    /** Puts the saved settings on top of .env. */
    public static void start() {
        try {
            SqlRow row = DB.sqlQuery("SELECT `value` FROM `server_settings` WHERE `name` = 'mail'").findOne();
            if (row != null) {
                current = MAPPER.readValue(row.getString("value"), MailSettings.class);
            }
            letEverybodyIn();
        } catch (Exception e) {
            logger.error("The saved mail settings could not be read, using .env", e);
        }
    }

    public static synchronized void save(int actorId, JsonNode changes) throws Invalid {
        MailSettings next = current.with(changes);
        ObjectNode value = MAPPER.valueToTree(next);
        DB.sqlUpdate("REPLACE INTO `server_settings` (`name`, `value`) VALUES ('mail', :value)")
                .setParameter("value", value.toString())
                .execute();
        current = next;
        letEverybodyIn();
        AdminActions.logSettings(actorId, next.enabled
                ? "Changed the mail server: " + next.host + ":" + next.port
                : "Switched emails off");
    }

    /** Nobody can wait for a mail that is never sent. lazer.jar looks at the same column. */
    private static void letEverybodyIn() {
        if (!current.enabled) {
            int accounts = DB.sqlUpdate("UPDATE `users` SET `email_verified` = 1 WHERE `email_verified` = 0").execute();
            if (accounts > 0) {
                logger.info("Emails are off, <{}> accounts no longer wait for one", accounts);
            }
        }
    }

    /** @return these settings with what is in {@code changes}. The password stays when none is sent, but only for the same server and user. */
    public MailSettings with(JsonNode changes) throws Invalid {
        MailSettings next = new MailSettings(
                changes.path("enabled").asBoolean(enabled),
                text(changes, "host", host),
                changes.has("port") ? changes.get("port").asInt(0) : port,
                text(changes, "user", user),
                changes.path("password").asText(""),
                text(changes, "from", from),
                text(changes, "security", security));
        next.validate();

        if (next.user.isEmpty()) {
            return next.withPassword("");
        }
        if (!next.password.isEmpty()) {
            return next;
        }
        if (password.isEmpty()) {
            if (next.enabled) {
                throw new Invalid("Enter the password of the mail account.");
            }
            return next;
        }
        if (!next.host.equalsIgnoreCase(host) || !next.user.equals(user)) {
            throw new Invalid("Enter the password again. The saved one belongs to another mail server or user.");
        }
        return next.withPassword(password);
    }

    private void validate() throws Invalid {
        if (enabled && host.isEmpty()) {
            throw new Invalid("Enter the mail server.");
        }
        if (!host.isEmpty() && !HOST.matcher(host).matches()) {
            throw new Invalid("The mail server is only a name, like smtp.example.com, without https:// and without the port.");
        }
        if (port < 1 || port > 65535) {
            throw new Invalid("The port must be a number from 1 to 65535. Most mail servers use 587 or 465.");
        }
        if (user.length() > MAX_LENGTH || password.length() > MAX_LENGTH) {
            throw new Invalid("The user name and the password can have at most " + MAX_LENGTH + " characters.");
        }
        if (!from.isEmpty() && (from.length() > MAX_LENGTH || !ADDRESS.matcher(from).matches())) {
            throw new Invalid("The sender must be an email address.");
        }
        if (!List.of("", "ssl", "starttls", "none").contains(security)) {
            throw new Invalid("There is no such encryption.");
        }
    }

    private MailSettings withPassword(String other) {
        return new MailSettings(enabled, host, port, user, other, from, security);
    }

    /** The address the mails come from. */
    public String sender() {
        if (!from.isEmpty()) {
            return from;
        }
        return ADDRESS.matcher(user).matches() ? user : "noreply@" + domain();
    }

    /** The encryption to use, never empty. */
    public String encryption() {
        return !security.isEmpty() ? security : port == 465 ? "ssl" : "starttls";
    }

    static String domain() {
        String domain = App.server == null ? null : App.server.enviromentConfig.getDomain();
        return domain == null || domain.isBlank() ? "localhost" : domain;
    }

    /** Keeps the password out of every log. */
    @Override
    public String toString() {
        return "MailSettings[" + (enabled ? host + ":" + port : "off") + "]";
    }

    private static String text(JsonNode changes, String name, String old) {
        return changes.has(name) ? changes.get(name).asText("").strip() : old;
    }

    private static MailSettings fromEnvironment() {
        String host = env("SMTP_HOST");
        String from = env("SMTP_FROM");
        // Some write the sender as "Name <address>".
        from = from.substring(from.lastIndexOf('<') + 1).replace(">", "").strip();
        String port = env("SMTP_PORT");
        return new MailSettings(!host.isEmpty(), host, port.matches("\\d{1,5}") ? Integer.parseInt(port) : DEFAULT_PORT,
                env("SMTP_USER"), env("SMTP_PASS"), from, env("SMTP_TLS").toLowerCase(Locale.ROOT));
    }

    private static String env(String key) {
        String value = System.getProperty(key, System.getenv(key));
        return value == null ? "" : value.strip();
    }
}
