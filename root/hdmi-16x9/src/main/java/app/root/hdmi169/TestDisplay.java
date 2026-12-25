package app.root.hdmi169;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// A display that exists only on this phone: it answers like a TV, checks the stream and shows it nowhere.
final class TestDisplay {
    private static final String FORMATS = "38 00 02 10 0001FFFF 00000000 00000000 00 0000 0000 00 none none, "
            + "01 08 0001FFFF 00000000 00000000 00 0000 0000 00 none none";
    private static final Pattern PRESENTATION = Pattern.compile("(rtsp://\\S+)");

    private static final int MOST_RECENT = 180;
    private static final int SOUND = 1920;

    interface Viewer {
        void picture(byte[] data, int length, boolean key);
    }

    interface Ear {
        void samples(byte[] pcm);
    }

    volatile int frames;
    volatile int sounds;
    volatile int loudest;
    volatile int keyFrames;
    volatile int lost;
    volatile int errors;
    volatile long bytes;
    private final Link link;
    private int cseq;
    private int sequence = -1;
    private int counter = -1;
    private int pmtPid = -1;
    private int videoPid = -1;
    private int soundPid = -1;
    private int soundCounter = -1;
    private final byte[] pcm = new byte[4 + SOUND];
    private int heard;
    private Ear ear;
    private volatile boolean closed;
    private volatile Viewer viewer;
    private Viewer ready;
    private final List<byte[]> recent = new ArrayList<>();
    private byte[] shown = new byte[1 << 16];
    private int filled;
    private boolean shownKey;

    TestDisplay(Link link) {
        this.link = link;
    }

    void listen(Ear by) {
        ear = by;
    }

    void start() {
        thread(this::talk, "hdmi169-test");
    }

    void watch(Viewer by) {
        viewer = by;
        if (by == null) return;
        thread(() -> {
            try {
                // A still screen sends nothing new, so what's on it now comes from here.
                synchronized (recent) {
                    for (int i = 0; i < recent.size(); i++) by.picture(recent.get(i), recent.get(i).length, i == 0);
                    ready = by;
                }
                ask("SET_PARAMETER " + Rtsp.URL, "", "wfd_idr_request\r\n");
            } catch (Throwable t) {
                close();
            }
        }, "hdmi169-test-ask");
    }

    private static void thread(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        t.start();
    }

    private void talk() {
        try {
            BufferedInputStream in = new BufferedInputStream(link.in());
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
                        + "\r\nwfd_audio_codecs: LPCM 00000003 00\r\nwfd_client_rtp_ports: RTP/AVP/UDP;unicast "
                        + link.packetPort() + " 0 mode=play\r\n" : "");
                if (!greeted) {
                    greeted = true;
                    ask("OPTIONS *", "Require: org.wfa.wfd1.0\r\n", "");
                }
                Matcher given = PRESENTATION.matcher(m.body.getOrDefault("wfd_presentation_url", ""));
                if (given.find()) url = given.group(1);
                String trigger = m.body.getOrDefault("wfd_trigger_method", "");
                if (trigger.equals("SETUP")) {
                    setup = ask("SETUP " + url, "Transport: RTP/AVP/UDP;unicast;client_port=" + link.packetPort() + "\r\n", "");
                } else if (trigger.equals("TEARDOWN")) {
                    ask("TEARDOWN " + url, "Session: 1\r\n", "");
                }
            }
        } catch (Throwable t) {
            close();
        }
    }

    private synchronized int ask(String line, String extra, String body) throws IOException {
        link.write(Rtsp.build(line + " RTSP/1.0", ++cseq, extra, body));
        return cseq;
    }

    private synchronized void answer(int seq, String body) throws IOException {
        link.write(Rtsp.build("RTSP/1.0 200 OK", seq, "", body));
    }

    private void receive() {
        Thread.currentThread().setPriority(Thread.MAX_PRIORITY);
        byte[] buffer = new byte[2048];
        try {
            while (!closed) {
                int length = link.receive(buffer);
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
                    soundCounter = -1;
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
            if (!table(b, at + 5) || b[at + 17] != 0x1b) return;
            videoPid = (b[at + 18] & 0x1f) << 8 | b[at + 19] & 0xff;
            int second = at + 22 + b[at + 21];
            if (b[at + 7] > 28 && b[second] == (byte) 0x83) soundPid = (b[second + 1] & 0x1f) << 8 | b[second + 2] & 0xff;
        } else if (pid == soundPid) {
            sound(b, at, start);
        } else if (pid == videoPid) {
            int next = b[at + 3] & 15;
            if (counter >= 0 && next != (counter + 1 & 15)) errors++;
            counter = next;
            int data = at + 4 + ((b[at + 3] & 0x20) != 0 ? 1 + (b[at + 4] & 0xff) : 0);
            if (start) {
                int before = keyFrames;
                picture(b, data, at + TsMuxer.PACKET);
                view(keyFrames != before);
                data += 9 + (b[data + 8] & 0xff);
            }
            keep(b, data, at + TsMuxer.PACKET - data);
        }
    }

    private void sound(byte[] b, int at, boolean start) {
        int next = b[at + 3] & 15;
        if (soundCounter >= 0 && next != (soundCounter + 1 & 15)) errors++;
        soundCounter = next;
        int data = at + 4 + ((b[at + 3] & 0x20) != 0 ? 1 + (b[at + 4] & 0xff) : 0);
        if (start) {
            if (b[data + 3] != (byte) 0xbd) errors++;
            data += 9 + (b[data + 8] & 0xff);
            heard = 0;
        }
        int length = Math.min(at + TsMuxer.PACKET - data, pcm.length - heard);
        System.arraycopy(b, data, pcm, heard, length);
        heard += length;
        if (heard < pcm.length) return;
        heard = 0;
        sounds++;
        int peak = 0;
        for (int i = 4; i < pcm.length; i += 32) peak = Math.max(peak, Math.abs(pcm[i] << 8 | pcm[i + 1] & 0xff));
        loudest = Math.max(peak, loudest * 9 / 10);
        if (ear != null) ear.samples(Arrays.copyOfRange(pcm, 4, pcm.length));
    }

    private void view(boolean nextIsKey) {
        synchronized (recent) {
            if (shownKey || recent.size() >= MOST_RECENT) recent.clear();
            if (filled > 0 && (shownKey || !recent.isEmpty())) recent.add(Arrays.copyOf(shown, filled));
            Viewer to = viewer;
            if (to != null && to == ready && filled > 0) to.picture(shown, filled, shownKey);
        }
        filled = 0;
        shownKey = nextIsKey;
    }

    private void keep(byte[] b, int from, int length) {
        if (length <= 0) return;
        if (filled + length > shown.length) shown = Arrays.copyOf(shown, shown.length * 2);
        System.arraycopy(b, from, shown, filled, length);
        filled += length;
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

    void close() {
        closed = true;
        try {
            link.close();
        } catch (IOException ignored) {
        }
    }
}
