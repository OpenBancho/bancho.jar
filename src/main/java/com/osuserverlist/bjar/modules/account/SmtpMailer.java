package com.osuserverlist.bjar.modules.account;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.osuserverlist.bjar.App;

/** Minimal zero-dependency SMTP client over JDK sockets. Uses {@link MailSettings} and does nothing while emails are off. */
public final class SmtpMailer {

    private static final Logger logger = LoggerFactory.getLogger(SmtpMailer.class);
    private static final int TIMEOUT_MS = 10_000;
    /** The website waits ten seconds for an answer. */
    private static final int TEST_SECONDS = 8;

    public enum Result {
        SENT,
        /** The mail server works, but does not take this recipient. */
        RECIPIENT_REFUSED,
        /** Emails are off, or the mail server cannot be used at the moment. */
        UNAVAILABLE
    }

    /** What the mail server answered instead of doing what it was asked. */
    static final class Refused extends IOException {
        private final String step;

        Refused(String step, String answer) {
            super(answer);
            this.step = step;
        }
    }

    private SmtpMailer() {
    }

    public static boolean isConfigured() {
        return MailSettings.current().enabled();
    }

    public static String sanitizeHeader(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[\\r\\n]+", " ").trim();
    }

    /** Sends a plain-text email. */
    public static Result send(String to, String subject, String body) {
        MailSettings settings = MailSettings.current();
        if (!settings.enabled()) {
            return Result.UNAVAILABLE;
        }
        try {
            deliver(settings, to, subject, body);
            return Result.SENT;
        } catch (IOException e) {
            logger.error("An email could not be sent. {}", explain(e, settings));
            return e instanceof Refused refused && refused.step.equals("RCPT") ? Result.RECIPIENT_REFUSED : Result.UNAVAILABLE;
        }
    }

    /** Sends a mail with settings that need not be saved. @return what went wrong, or null when the mail server took the mail */
    public static String test(MailSettings settings, String to) {
        FutureTask<Void> delivery = new FutureTask<>(() -> {
            deliver(settings, to, "Test email", "This is a test email from " + MailSettings.domain() + ".\n\n"
                    + "Your server can send emails, for example for new passwords.");
            return null;
        });
        Thread.startVirtualThread(delivery);
        try {
            delivery.get(TEST_SECONDS, TimeUnit.SECONDS);
            return null;
        } catch (TimeoutException e) {
            return explain(new SocketTimeoutException(), settings);
        } catch (ExecutionException e) {
            return e.getCause() instanceof IOException cause ? explain(cause, settings) : "The email could not be sent.";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "The email could not be sent.";
        }
    }

    /** In words for whoever set the mail server up. */
    static String explain(IOException e, MailSettings settings) {
        String server = settings.host() + " on port " + settings.port();
        return switch (e) {
            case Refused refused when refused.step.equals("AUTH") ->
                "The mail server refused the user name or the password. It said: " + e.getMessage();
            case Refused refused when refused.step.equals("RCPT") ->
                "The mail server does not send to this address. It said: " + e.getMessage();
            case Refused refused when refused.step.equals("STARTTLS") ->
                "The mail server does not offer STARTTLS on port " + settings.port() + ". It said: " + e.getMessage();
            case Refused refused -> "The mail server refused the email. It said: " + e.getMessage();
            case UnknownHostException unknown -> "There is no server with the name " + settings.host() + ".";
            case SSLException ssl -> "No secure connection to " + server + " was possible. Port 465 usually needs SSL, port 587 STARTTLS,"
                    + " and the certificate has to belong to this server name.";
            case SocketTimeoutException timeout -> "There was no answer from " + server
                    + ". Check the port and the encryption. Some hosting providers block mail ports.";
            case SocketException socket -> "No connection to " + server + " was possible. Check the name and the port.";
            default -> "The connection to " + server + " broke off. Check the port and the encryption.";
        };
    }

    static void deliver(MailSettings settings, String to, String subject, String body) throws IOException {
        String recipient = sanitizeHeader(to);
        // Anything else could end the address and start a command of its own.
        if (!recipient.matches("[^\\s<>]+@[^\\s<>]+")) {
            throw new Refused("RCPT", "not an email address");
        }

        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress(settings.host(), settings.port()), TIMEOUT_MS);
            plain.setSoTimeout(TIMEOUT_MS);

            String encryption = settings.encryption();
            Connection connection = new Connection(encryption.equals("ssl") ? encrypt(plain, settings) : plain);
            connection.read("CONNECT", 220);
            String abilities = connection.ask("EHLO", "EHLO " + MailSettings.domain(), 250);

            if (encryption.equals("starttls")) {
                connection.ask("STARTTLS", "STARTTLS", 220);
                connection = new Connection(encrypt(plain, settings));
                abilities = connection.ask("EHLO", "EHLO " + MailSettings.domain(), 250);
            }

            if (!settings.user().isEmpty()) {
                logIn(connection, abilities, settings);
            }

            connection.ask("MAIL", "MAIL FROM:<" + settings.sender() + ">", 250);
            connection.ask("RCPT", "RCPT TO:<" + recipient + ">", 250, 251);
            connection.ask("DATA", "DATA", 354);
            connection.ask("DATA", message(settings, recipient, subject, body) + ".", 250);
            connection.write("QUIT");
        }
    }

    private static void logIn(Connection connection, String abilities, MailSettings settings) throws IOException {
        // Most servers know both ways, some only one of them.
        if (abilities.toUpperCase(Locale.ROOT).matches("(?s).*AUTH[ =][^\\n]*\\bLOGIN\\b.*")) {
            connection.ask("AUTH", "AUTH LOGIN", 334);
            connection.ask("AUTH", base64(settings.user()), 334);
            connection.ask("AUTH", base64(settings.password()), 235);
        } else {
            connection.ask("AUTH", "AUTH PLAIN " + base64("\0" + settings.user() + "\0" + settings.password()), 235);
        }
    }

    static String message(MailSettings settings, String to, String subject, String body) {
        StringBuilder data = new StringBuilder();
        String name = App.server == null ? "" : sanitizeHeader(App.server.config.getServerName());
        data.append("From: ").append(name.isEmpty() ? "" : displayName(name) + " ")
                .append('<').append(settings.sender()).append(">\r\n");
        data.append("To: ").append(to).append("\r\n");
        data.append("Subject: ").append(sanitizeHeader(subject)).append("\r\n");
        // Mails without these two often end up as spam.
        data.append("Date: ").append(DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC))).append("\r\n");
        data.append("Message-ID: <").append(UUID.randomUUID()).append('@').append(MailSettings.domain()).append(">\r\n");
        data.append("MIME-Version: 1.0\r\n");
        data.append("Content-Type: text/plain; charset=UTF-8\r\n");
        data.append("Content-Transfer-Encoding: 8bit\r\n\r\n");

        // Dot-stuff body lines per RFC 5321
        String normalizedBody = (body == null ? "" : body).replace("\r\n", "\n").replace('\r', '\n');
        for (String line : normalizedBody.split("\n", -1)) {
            if (line.startsWith(".")) {
                data.append('.');
            }
            data.append(line).append("\r\n");
        }
        return data.toString();
    }

    /** A name as it may stand in a header: quoted, or encoded in short pieces when it is not plain English. */
    private static String displayName(String name) {
        if (name.chars().allMatch(c -> c >= 32 && c < 127)) {
            return '"' + name.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
        }
        int[] letters = name.codePoints().toArray();
        StringBuilder encoded = new StringBuilder();
        for (int i = 0; i < letters.length; i += 10) {
            encoded.append(i == 0 ? "" : " ").append("=?UTF-8?B?")
                    .append(base64(new String(letters, i, Math.min(10, letters.length - i)))).append("?=");
        }
        return encoded.toString();
    }

    private static Socket encrypt(Socket plain, MailSettings settings) throws IOException {
        SSLSocket socket = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                .createSocket(plain, settings.host(), settings.port(), true);
        // Without this Java accepts the certificate of any host, and with it the password of the mail account goes to that host.
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(parameters);
        socket.startHandshake();
        return socket;
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static final class Connection {
        private final BufferedReader in;
        private final OutputStream out;

        Connection(Socket socket) throws IOException {
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = socket.getOutputStream();
        }

        void write(String line) throws IOException {
            out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        String ask(String step, String line, int... expected) throws IOException {
            write(line);
            return read(step, expected);
        }

        /** @return the whole answer, which can have several lines */
        String read(String step, int... expected) throws IOException {
            StringBuilder answer = new StringBuilder();
            String line;
            do {
                line = in.readLine();
                if (line == null || line.length() < 3 || answer.length() > 20_000) {
                    throw new IOException("No proper answer to " + step);
                }
                answer.append(line).append('\n');
            } while (line.length() > 3 && line.charAt(3) == '-');

            for (int code : expected) {
                if (line.startsWith(String.valueOf(code))) {
                    return answer.toString();
                }
            }
            String text = answer.toString().strip().replaceAll("\\s+", " ");
            throw new Refused(step, text.length() > 300 ? text.substring(0, 300) + "..." : text);
        }
    }
}
