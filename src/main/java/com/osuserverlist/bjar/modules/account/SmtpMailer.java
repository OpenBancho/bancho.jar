package com.osuserverlist.bjar.modules.account;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minimal zero-dependency SMTP client over JDK sockets.
 *
 * <p>Reads {@code SMTP_HOST}, {@code SMTP_PORT} (default {@code 587}), {@code SMTP_USER},
 * {@code SMTP_PASS}, {@code SMTP_FROM}, and {@code SMTP_TLS} ({@code starttls|ssl|none}).
 * Cleanly disabled when {@code SMTP_HOST} is blank.</p>
 */
public final class SmtpMailer {

    private static final Logger logger = LoggerFactory.getLogger(SmtpMailer.class);
    private static final int TIMEOUT_MS = 10_000;

    private SmtpMailer() {
    }

    public static boolean isConfigured() {
        String host = env("SMTP_HOST");
        return host != null && !host.isBlank();
    }

    public static String sanitizeHeader(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("[\\r\\n]+", " ").trim();
    }

    /** Sends a plain-text email. Returns {@code false} when disabled or delivery fails. */
    public static boolean send(String to, String subject, String body) {
        String host = env("SMTP_HOST");
        if (host == null || host.isBlank()) {
            return false;
        }
        int port = parsePort(env("SMTP_PORT"));
        String user = env("SMTP_USER");
        String pass = env("SMTP_PASS");
        String from = env("SMTP_FROM");
        if (from == null || from.isBlank()) {
            from = user != null && !user.isBlank() ? user : "noreply@localhost";
        }
        String tlsMode = env("SMTP_TLS");
        if (tlsMode == null || tlsMode.isBlank()) {
            tlsMode = port == 465 ? "ssl" : "starttls";
        } else {
            tlsMode = tlsMode.trim().toLowerCase(Locale.ROOT);
        }

        String safeTo = sanitizeHeader(to);
        String safeFrom = sanitizeHeader(from);
        String safeSubject = sanitizeHeader(subject);
        if (safeTo.isEmpty()) {
            return false;
        }

        try {
            if ("ssl".equals(tlsMode)) {
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                try (SSLSocket socket = (SSLSocket) factory.createSocket(host, port)) {
                    socket.setSoTimeout(TIMEOUT_MS);
                    checkHostName(socket);
                    socket.startHandshake();
                    performSmtp(socket, host, user, pass, safeFrom, safeTo, safeSubject, body, false);
                }
            } else {
                try (Socket plain = new Socket()) {
                    plain.connect(new InetSocketAddress(host, port), TIMEOUT_MS);
                    plain.setSoTimeout(TIMEOUT_MS);
                    performSmtp(plain, host, user, pass, safeFrom, safeTo, safeSubject, body,
                            "starttls".equals(tlsMode));
                }
            }
            return true;
        } catch (IOException e) {
            logger.error("SMTP send to <{}> failed: {}", safeTo, e.getMessage());
            return false;
        }
    }

    /** Without this Java accepts the certificate of any host, and with it the password of the mail account goes to that host. */
    private static void checkHostName(SSLSocket socket) {
        SSLParameters parameters = socket.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        socket.setSSLParameters(parameters);
    }

    private static void performSmtp(Socket socket, String host, String user, String pass,
            String from, String to, String subject, String body, boolean startTls) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

        expect(in, 220);
        command(in, out, "EHLO localhost", 250);

        if (startTls) {
            command(in, out, "STARTTLS", 220);
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket tls = (SSLSocket) factory.createSocket(socket, host, socket.getPort(), true);
            tls.setSoTimeout(TIMEOUT_MS);
            checkHostName(tls);
            tls.startHandshake();
            in = new BufferedReader(new InputStreamReader(tls.getInputStream(), StandardCharsets.UTF_8));
            out = new BufferedWriter(new OutputStreamWriter(tls.getOutputStream(), StandardCharsets.UTF_8));
            command(in, out, "EHLO localhost", 250);
        }

        if (user != null && !user.isBlank() && pass != null) {
            command(in, out, "AUTH LOGIN", 334);
            command(in, out, Base64.getEncoder().encodeToString(user.getBytes(StandardCharsets.UTF_8)), 334);
            command(in, out, Base64.getEncoder().encodeToString(pass.getBytes(StandardCharsets.UTF_8)), 235);
        }

        command(in, out, "MAIL FROM:<" + from + ">", 250);
        command(in, out, "RCPT TO:<" + to + ">", 250, 251);
        command(in, out, "DATA", 354);

        StringBuilder data = new StringBuilder();
        data.append("From: ").append(from).append("\r\n");
        data.append("To: ").append(to).append("\r\n");
        data.append("Subject: ").append(subject).append("\r\n");
        data.append("MIME-Version: 1.0\r\n");
        data.append("Content-Type: text/plain; charset=UTF-8\r\n\r\n");

        // Dot-stuff body lines per RFC 5321
        String normalizedBody = (body == null ? "" : body).replace("\r\n", "\n").replace('\r', '\n');
        for (String line : normalizedBody.split("\n", -1)) {
            if (line.startsWith(".")) {
                data.append('.');
            }
            data.append(line).append("\r\n");
        }
        data.append(".\r\n");

        out.write(data.toString());
        out.flush();
        expect(in, 250);

        out.write("QUIT\r\n");
        out.flush();
    }

    private static void command(BufferedReader in, BufferedWriter out, String line, int... expectedCodes)
            throws IOException {
        out.write(line);
        out.write("\r\n");
        out.flush();
        expect(in, expectedCodes);
    }

    private static void expect(BufferedReader in, int... expectedCodes) throws IOException {
        String lastLine = null;
        String line;
        while ((line = in.readLine()) != null) {
            lastLine = line;
            if (line.length() < 4 || line.charAt(3) != '-') {
                break;
            }
        }
        if (lastLine == null || lastLine.length() < 3) {
            throw new IOException("Unexpected EOF from SMTP server");
        }
        int code;
        try {
            code = Integer.parseInt(lastLine.substring(0, 3));
        } catch (NumberFormatException e) {
            throw new IOException("Malformed SMTP response: " + lastLine);
        }
        for (int expected : expectedCodes) {
            if (code == expected) {
                return;
            }
        }
        throw new IOException("SMTP error " + lastLine);
    }

    private static int parsePort(String raw) {
        if (raw == null || raw.isBlank()) {
            return 587;
        }
        try {
            int p = Integer.parseInt(raw.trim());
            return p > 0 && p <= 65535 ? p : 587;
        } catch (NumberFormatException e) {
            return 587;
        }
    }

    private static String env(String key) {
        String value = System.getProperty(key);
        return value != null ? value : System.getenv(key);
    }
}
