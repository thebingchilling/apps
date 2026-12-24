package app.root.hdmi169;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.Socket;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// A display that exists only on this phone: it answers like a TV, checks the stream and shows it nowhere.
final class TestDisplay {
    private static final String FORMATS = "38 00 02 10 0001FFFF 00000000 00000000 00 0000 0000 00 none none, "
            + "01 08 0001FFFF 00000000 00000000 00 0000 0000 00 none none";
    private static final Pattern PRESENTATION = Pattern.compile("(rtsp://\\S+)");

    volatile int frames;
    volatile int keyFrames;
    volatile int lost;
    volatile int errors;
    volatile long bytes;
    private final int port;
    private final InetAddress address;
    private Socket socket;
    private DatagramSocket rtp;
    private OutputStream out;
    private int cseq;
    private int sequence = -1;
    private int counter = -1;
    private int pmtPid = -1;
    private int videoPid = -1;
    private volatile boolean closed;

    TestDisplay(InetAddress address, int port) {
        this.address = address;
        this.port = port;
    }

    void start() {
        thread(this::talk, "hdmi169-test");
    }

    // Waits for the connection being made in talk().
    synchronized boolean owns(int clientPort) {
        return socket != null && socket.getLocalPort() == clientPort;
    }

    private static void thread(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    private void talk() {
        try {
            synchronized (this) {
                if (closed) return;
                socket = new Socket(address, port);
                rtp = new DatagramSocket(0, address);
            }
            rtp.setReceiveBufferSize(1 << 22);
            out = socket.getOutputStream();
            BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
            String url = Rtsp.URL + "/streamid=0";
            int setup = -1;
            boolean greeted = false;
            while (true) {
                Rtsp m = Rtsp.read(in);
                if (m.isResponse()) {
                    if (!m.isOk()) throw new IOException(m.first);
                    if (m.cseq() == setup) {
                        thread(this::receive, "hdmi169-test-rtp");
                        ask("PLAY " + url, "Session: 1\r\n", "");
                    }
                    continue;
                }
                boolean formats = m.method().equals("GET_PARAMETER") && m.body.containsKey("wfd_video_formats");
                answer(m.cseq(), formats ? "wfd_content_protection: none\r\nwfd_video_formats: " + FORMATS
                        + "\r\nwfd_audio_codecs: none\r\nwfd_client_rtp_ports: RTP/AVP/UDP;unicast "
                        + rtp.getLocalPort() + " 0 mode=play\r\n" : "");
                if (!greeted) {
                    greeted = true;
                    ask("OPTIONS *", "Require: org.wfa.wfd1.0\r\n", "");
                }
                Matcher given = PRESENTATION.matcher(m.body.getOrDefault("wfd_presentation_url", ""));
                if (given.find()) url = given.group(1);
                String trigger = m.body.getOrDefault("wfd_trigger_method", "");
                if (trigger.equals("SETUP")) {
                    setup = ask("SETUP " + url, "Transport: RTP/AVP/UDP;unicast;client_port=" + rtp.getLocalPort() + "\r\n", "");
                } else if (trigger.equals("TEARDOWN")) {
                    ask("TEARDOWN " + url, "Session: 1\r\n", "");
                }
            }
        } catch (Throwable t) {
            close();
        }
    }

    private synchronized int ask(String line, String extra, String body) throws IOException {
        out.write(Rtsp.build(line + " RTSP/1.0", ++cseq, extra, body));
        out.flush();
        return cseq;
    }

    private synchronized void answer(int seq, String body) throws IOException {
        out.write(Rtsp.build("RTSP/1.0 200 OK", seq, "", body));
        out.flush();
    }

    private void receive() {
        byte[] buffer = new byte[2048];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        try {
            while (!closed) {
                packet.setLength(buffer.length);
                rtp.receive(packet);
                int length = packet.getLength();
                if (length < 12 || (buffer[1] & 0x7f) != 33 || (length - 12) % TsMuxer.PACKET != 0) {
                    errors++;
                    continue;
                }
                int seq = (buffer[2] & 0xff) << 8 | buffer[3] & 0xff;
                int gap = sequence < 0 ? 0 : seq - sequence - 1 & 0xffff;
                sequence = seq;
                if (gap > 0) {
                    lost += gap;
                    counter = -1;
                    // What a TV does when its picture breaks up.
                    ask("SET_PARAMETER " + Rtsp.URL, "", "wfd_idr_request\r\n");
                }
                bytes += length;
                for (int i = 12; i < length; i += TsMuxer.PACKET) check(buffer, i);
            }
        } catch (Throwable t) {
            close();
        }
    }

    private void check(byte[] b, int at) {
        int pid = (b[at + 1] & 0x1f) << 8 | b[at + 2] & 0xff;
        boolean start = (b[at + 1] & 0x40) != 0;
        if (b[at] != 0x47) {
            errors++;
        } else if (pid == 0) {
            if (table(b, at + 5)) pmtPid = (b[at + 15] & 0x1f) << 8 | b[at + 16] & 0xff;
        } else if (pid == pmtPid) {
            if (table(b, at + 5) && b[at + 17] == 0x1b) videoPid = (b[at + 18] & 0x1f) << 8 | b[at + 19] & 0xff;
        } else if (pid == videoPid) {
            int next = b[at + 3] & 15;
            if (counter >= 0 && next != (counter + 1 & 15)) errors++;
            counter = next;
            if (start) picture(b, at + 4 + ((b[at + 3] & 0x20) != 0 ? 1 + (b[at + 4] & 0xff) : 0), at + TsMuxer.PACKET);
        }
    }

    private void picture(byte[] b, int at, int end) {
        if (at + 14 > end || b[at] != 0 || b[at + 1] != 0 || b[at + 2] != 1 || (b[at + 3] & 0xf0) != 0xe0) {
            errors++;
            return;
        }
        frames++;
        for (int i = at + 14; i + 3 < end; i++) {
            if (b[i] == 0 && b[i + 1] == 0 && b[i + 2] == 1 && ((b[i + 3] & 0x1f) == 7 || (b[i + 3] & 0x1f) == 5)) {
                keyFrames++;
                return;
            }
        }
    }

    private boolean table(byte[] b, int at) {
        int length = 3 + ((b[at + 1] & 0x0f) << 8 | b[at + 2] & 0xff);
        boolean good = length <= TsMuxer.PACKET - 5 && TsMuxer.crc(b, at, length) == 0;
        if (!good) errors++;
        return good;
    }

    synchronized void close() {
        closed = true;
        try {
            if (rtp != null) rtp.close();
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
    }
}
