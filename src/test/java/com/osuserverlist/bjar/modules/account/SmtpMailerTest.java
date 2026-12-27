package com.osuserverlist.bjar.modules.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class SmtpMailerTest {

    private static final MailSettings SAVED = new MailSettings(true, "smtp.example.com", 587, "me@example.com", "secret", "", "");

    /** Answers like a mail server and remembers what it was told. */
    private static final class FakeServer implements AutoCloseable {
        private final ServerSocket socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        private final List<String> heard = new CopyOnWriteArrayList<>();
        private final String auth;
        private final String refuse;

        FakeServer(String auth, String refuse) throws IOException {
            this.auth = auth;
            this.refuse = refuse;
            Thread.startVirtualThread(() -> {
                try (Socket client = socket.accept()) {
                    talk(client);
                } catch (IOException e) {
                    heard.add("broken: " + e);
                }
            });
        }

        private void talk(Socket client) throws IOException {
            BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
            say(client, "220-hello\r\n220 ready");
            boolean data = false;
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                heard.add(line);
                if (data) {
                    data = !line.equals(".");
                    if (!data) {
                        say(client, "250 taken");
                    }
                } else if (line.startsWith(refuse)) {
                    say(client, "550 no thanks");
                } else if (line.startsWith("EHLO")) {
                    say(client, "250-fake\r\n250-AUTH " + auth + "\r\n250 SIZE 1000");
                } else if (line.startsWith("AUTH LOGIN") || line.equals(base64("me"))) {
                    say(client, "334 go on");
                } else if (line.startsWith("AUTH PLAIN") || line.equals(base64("secret"))) {
                    say(client, "235 welcome");
                } else if (line.equals("DATA")) {
                    data = true;
                    say(client, "354 go on");
                } else {
                    say(client, "250 fine");
                }
            }
        }

        private static void say(Socket client, String line) throws IOException {
            client.getOutputStream().write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        }

        MailSettings settings() {
            return new MailSettings(true, "127.0.0.1", socket.getLocalPort(), "me", "secret", "from@example.com", "none");
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static String base64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static MailSettings with(String json) throws Exception {
        return SAVED.with(new ObjectMapper().readTree(json));
    }

    private static void refused(String json) {
        assertThrows(MailSettings.Invalid.class, () -> with(json), json);
    }

    @Test
    void aMailIsSentWithEitherWayToLogIn() throws Exception {
        try (FakeServer server = new FakeServer("PLAIN LOGIN", "never")) {
            assertNull(SmtpMailer.test(server.settings(), "to@example.com"));
            assertTrue(server.heard.containsAll(List.of("AUTH LOGIN", base64("me"), base64("secret"),
                    "MAIL FROM:<from@example.com>", "RCPT TO:<to@example.com>", "Subject: Test email", ".")), server.heard.toString());
            assertTrue(server.heard.stream().anyMatch(line -> line.startsWith("Message-ID: <")));
        }
        try (FakeServer server = new FakeServer("PLAIN", "never")) {
            assertNull(SmtpMailer.test(server.settings(), "to@example.com"));
            assertTrue(server.heard.contains("AUTH PLAIN " + base64("\0me\0secret")), server.heard.toString());
        }
    }

    @Test
    void whatWentWrongIsSaidInWords() throws Exception {
        try (FakeServer server = new FakeServer("LOGIN", "AUTH")) {
            String problem = SmtpMailer.test(server.settings(), "to@example.com");
            assertTrue(problem.contains("refused the user name or the password") && problem.contains("550 no thanks"), problem);
            assertFalse(problem.contains("secret"));
        }
        try (FakeServer server = new FakeServer("LOGIN", "RCPT")) {
            assertTrue(SmtpMailer.test(server.settings(), "to@example.com").contains("does not send to this address"));
        }
        try (FakeServer server = new FakeServer("LOGIN", "STARTTLS")) {
            MailSettings settings = server.settings();
            MailSettings encrypted = new MailSettings(true, settings.host(), settings.port(), "me", "secret", "", "starttls");
            assertTrue(SmtpMailer.test(encrypted, "to@example.com").contains("does not offer STARTTLS"));
            assertFalse(server.heard.stream().anyMatch(line -> line.startsWith("AUTH")), "no password without encryption");
        }
        MailSettings closed;
        try (FakeServer server = new FakeServer("LOGIN", "never")) {
            closed = server.settings();
        }
        assertTrue(SmtpMailer.test(closed, "to@example.com").startsWith("No connection to 127.0.0.1"));
    }

    @Test
    void anAddressCannotHoldCommands() throws Exception {
        try (FakeServer server = new FakeServer("LOGIN", "never")) {
            SmtpMailer.test(server.settings(), "a@example.com>\r\nRCPT TO:<b@example.com");
            assertTrue(server.heard.isEmpty(), server.heard.toString());
        }
    }

    @Test
    void aLineWithADotDoesNotEndTheMail() {
        String mail = SmtpMailer.message(SAVED, "to@example.com", "a\r\nBcc: b@example.com", "one\n.\ntwo");
        assertTrue(mail.contains("Subject: a Bcc: b@example.com\r\n"), mail);
        assertTrue(mail.endsWith("one\r\n..\r\ntwo\r\n"), mail);
    }

    @Test
    void theSavedPasswordOnlyGoesWhereItBelongs() throws Exception {
        assertEquals("secret", with("{\"port\":465,\"password\":\"\"}").password());
        assertEquals("other", with("{\"host\":\"mail.example.org\",\"password\":\"other\"}").password());
        assertEquals("", with("{\"user\":\"\"}").password());
        refused("{\"host\":\"mail.example.org\"}");
        refused("{\"user\":\"you@example.com\"}");
        assertFalse(SAVED.toString().contains("secret"));
    }

    @Test
    void wrongValuesAreRefused() throws Exception {
        refused("{\"host\":\"\"}");
        refused("{\"host\":\"https://smtp.example.com\",\"password\":\"x\"}");
        refused("{\"host\":\"smtp.example.com:587\",\"password\":\"x\"}");
        refused("{\"port\":0}");
        refused("{\"port\":\"\"}");
        refused("{\"from\":\"nobody\"}");
        refused("{\"from\":\"a@b.c>\\r\\nRCPT TO:<d@e.f\"}");
        refused("{\"security\":\"magic\"}");
        assertFalse(with("{\"enabled\":false}").enabled());
    }

    @Test
    void theUsualValuesNeedNotBeEntered() throws Exception {
        assertEquals("starttls", SAVED.encryption());
        assertEquals("ssl", with("{\"port\":465}").encryption());
        assertEquals("none", with("{\"security\":\"none\"}").encryption());
        assertEquals("me@example.com", SAVED.sender());
        assertEquals("noreply@localhost", with("{\"user\":\"apikey\",\"password\":\"x\"}").sender());
        assertEquals("hello@example.com", with("{\"from\":\"hello@example.com\"}").sender());
    }
}
