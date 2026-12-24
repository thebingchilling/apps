package app.root.hdmi169;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class Rtsp {
    static final String URL = "rtsp://localhost/wfd1.0";
    private static final int MAX_HEAD = 8 * 1024;
    private static final int MAX_BODY = 16 * 1024;

    final String first;
    final Map<String, String> headers = new HashMap<>();
    final Map<String, String> body = new HashMap<>();

    private Rtsp(String first) {
        this.first = first;
    }

    static Rtsp read(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int end = 0;
        while (end < 4) {
            int c = in.read();
            if (c < 0) throw new EOFException("closed");
            // Blank lines between messages are allowed.
            if (head.size() == 0 && (c == '\r' || c == '\n')) continue;
            head.write(c);
            if (head.size() > MAX_HEAD) throw new IOException("message too long");
            end = c == (end % 2 == 0 ? '\r' : '\n') ? end + 1 : c == '\r' ? 1 : 0;
        }
        String[] lines = head.toString("UTF-8").split("\r\n");
        Rtsp message = new Rtsp(lines[0].trim());
        for (int i = 1; i < lines.length; i++) put(message.headers, lines[i]);
        int length = number(message.headers.get("content-length"), 0);
        if (length < 0 || length > MAX_BODY) throw new IOException("message too long");
        byte[] body = new byte[length];
        for (int done = 0; done < length; ) {
            int n = in.read(body, done, length - done);
            if (n < 0) throw new EOFException("closed");
            done += n;
        }
        for (String line : new String(body, StandardCharsets.UTF_8).split("\r?\n")) put(message.body, line);
        return message;
    }

    private static void put(Map<String, String> map, String line) {
        int colon = line.indexOf(':');
        String name = colon < 0 ? line : line.substring(0, colon);
        if (!name.trim().isEmpty()) {
            map.put(name.trim().toLowerCase(Locale.ROOT), colon < 0 ? "" : line.substring(colon + 1).trim());
        }
    }

    static int number(String s, int fallback) {
        try {
            return s == null ? fallback : Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    boolean isResponse() {
        return first.startsWith("RTSP/");
    }

    boolean isOk() {
        String[] parts = first.split(" ");
        return parts.length > 1 && parts[1].equals("200");
    }

    String method() {
        return first.split(" ")[0];
    }

    int cseq() {
        return number(headers.get("cseq"), -1);
    }

    static byte[] build(String first, int cseq, String extra, String body) {
        String text = first + "\r\nCSeq: " + cseq + "\r\n" + extra;
        if (!body.isEmpty()) {
            text += "Content-Type: text/parameters\r\nContent-Length: " + body.length() + "\r\n";
        }
        return (text + "\r\n" + body).getBytes(StandardCharsets.UTF_8);
    }
}
