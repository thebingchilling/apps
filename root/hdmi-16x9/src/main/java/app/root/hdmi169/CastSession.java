package app.root.hdmi169;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// The phone's side of a Miracast session. No Android classes, so it can be run and checked on a computer.
final class CastSession implements Runnable {
    static final int PORT = 7236;
    private static final int OLD_DONGLE_PORT = 19000;
    private static final int TS_PER_RTP = 7;
    private static final int BURST = 10;
    private static final int REPLY_MS = 15_000;
    private static final int SILENCE_MS = 60_000;
    private static final int KEEP_ALIVE_MS = 20_000;
    private static final int GOODBYE_MS = 1_000;
    private static final long WINDOW_NS = 1_000_000_000L;
    private static final long STUCK_NS = 2_000_000;
    private static final long TOO_STUCK_NS = 100_000_000;
    private static final int LOWEST = 25;
    private static final int CALM_WINDOWS = 5;
    private static final int PCM_48K = 2;
    private static final Pattern PCM = Pattern.compile("LPCM\\s+([0-9A-Fa-f]{8})");
    private static final Pattern CLIENT_PORT = Pattern.compile("client_port=(\\d+)(-(\\d+))?");

    interface Video {
        boolean fullHd60();

        void start(VideoMode mode, Frames frames) throws Exception;

        void keyFrame();

        void quality(int percent);

        void stop();
    }

    interface Sound {
        // 48 kHz, 16-bit, stereo, highest byte first.
        void start(Samples samples);

        void stop();
    }

    interface Samples {
        void samples(byte[] pcm, long ptsUs);
    }

    interface Frames {
        void frame(byte[] data, long ptsUs, boolean key);
    }

    interface Listener {
        void playing(VideoMode mode);

        void ended(String problem);
    }

    private enum Step { HELLO, ASK_FORMATS, SET_FORMAT, TRIGGER, OTHER }

    private final Link link;
    private final Video video;
    private final Sound sound;
    private final Listener listener;
    private final Map<Integer, Step> waiting = new HashMap<>();
    private TsMuxer muxer;
    private boolean audible;
    private final byte[] packet = new byte[12 + TS_PER_RTP * TsMuxer.PACKET];
    private boolean ready;
    private int clientPort;
    private VideoMode mode;
    private String rtpPorts;
    private int cseq;
    private int sequence;
    private int sendErrors;
    private long window;
    private long stuck;
    private int calm;
    private int quality = 100;
    private boolean started;
    private volatile boolean paused;
    private volatile boolean closed;
    private volatile boolean broken;

    CastSession(Link link, Video video, Sound sound, Listener listener) {
        this.link = link;
        this.video = video;
        this.sound = sound;
        this.listener = listener;
    }

    void start() {
        new Thread(this, "hdmi169-cast").start();
    }

    @Override
    public void run() {
        String problem = null;
        try {
            link.readTimeout(REPLY_MS);
            talk(new BufferedInputStream(link.in()));
        } catch (SocketTimeoutException e) {
            problem = started ? "The display stopped answering" : "The display didn't answer";
        } catch (Throwable t) {
            problem = started ? "The connection was lost" : "Couldn't connect: " + t.getMessage();
        } finally {
            boolean asked = closed;
            close();
            try {
                if (started) video.stop();
            } catch (Throwable ignored) {
            }
            try {
                sound.stop();
            } catch (Throwable ignored) {
            }
            listener.ended(broken ? "The picture couldn't be sent" : asked ? null : problem);
        }
    }

    private void talk(BufferedInputStream in) throws Exception {
        request(Step.HELLO, "OPTIONS *", "Require: org.wfa.wfd1.0\r\n", "");
        while (!closed) {
            Rtsp message = Rtsp.read(in);
            if (message.isResponse()) {
                answered(message);
            } else if (!asked(message)) {
                return;
            }
        }
    }

    private void answered(Rtsp message) throws IOException {
        Step step = waiting.remove(message.cseq());
        if (step == null || step == Step.OTHER) return;
        if (!message.isOk()) throw new IOException("the display refused " + step + " (" + message.first + ")");
        if (step == Step.ASK_FORMATS) {
            mode = VideoMode.choose(message.body.get("wfd_video_formats"), video.fullHd60());
            rtpPorts = message.body.get("wfd_client_rtp_ports");
            Matcher pcm = PCM.matcher(message.body.getOrDefault("wfd_audio_codecs", ""));
            audible = pcm.find() && (Long.parseLong(pcm.group(1), 16) & PCM_48K) != 0;
            muxer = new TsMuxer(audible);
            if (rtpPorts == null) rtpPorts = "RTP/AVP/UDP;unicast " + OLD_DONGLE_PORT + " 0 mode=play";
            request(Step.SET_FORMAT, "SET_PARAMETER " + Rtsp.URL, "", "wfd_video_formats: " + mode.spec()
                    + (audible ? "\r\nwfd_audio_codecs: LPCM 0000000" + PCM_48K + " 00" : "") + "\r\nwfd_presentation_URL: rtsp://" + link.address()
                    + "/wfd1.0/streamid=0 none\r\nwfd_client_rtp_ports: " + rtpPorts + "\r\n");
        } else if (step == Step.SET_FORMAT) {
            request(Step.TRIGGER, "SET_PARAMETER " + Rtsp.URL, "", "wfd_trigger_method: SETUP\r\n");
        }
    }

    private boolean asked(Rtsp message) throws Exception {
        int seq = message.cseq();
        switch (message.method()) {
            case "OPTIONS":
                reply(seq, "Public: org.wfa.wfd1.0, SETUP, TEARDOWN, PLAY, PAUSE, GET_PARAMETER, SET_PARAMETER\r\n");
                if (mode == null) {
                    request(Step.ASK_FORMATS, "GET_PARAMETER " + Rtsp.URL, "", "wfd_content_protection\r\n"
                            + "wfd_video_formats\r\nwfd_audio_codecs\r\nwfd_client_rtp_ports\r\n");
                }
                return true;
            case "SETUP":
                setup(seq, message.headers.get("transport"));
                return true;
            case "PLAY":
                if (!ready) {
                    send(Rtsp.build("RTSP/1.0 455 Method Not Valid in This State", seq, "", ""));
                    return true;
                }
                reply(seq, "Session: 1\r\nRange: npt=now-\r\n");
                play();
                return true;
            case "PAUSE":
                paused = true;
                reply(seq, "Session: 1\r\n");
                return true;
            case "TEARDOWN":
                reply(seq, "Session: 1\r\nConnection: close\r\n");
                return false;
            case "SET_PARAMETER":
                reply(seq, "");
                if (message.body.containsKey("wfd_idr_request") && started) video.keyFrame();
                return true;
            case "GET_PARAMETER":
                reply(seq, "");
                return true;
            default:
                send(Rtsp.build("RTSP/1.0 501 Not Implemented", seq, "", ""));
                return true;
        }
    }

    private void setup(int seq, String transport) throws IOException {
        if (transport == null || !transport.startsWith("RTP/AVP") || transport.startsWith("RTP/AVP/TCP")
                || ready || mode == null) {
            send(Rtsp.build("RTSP/1.0 461 Unsupported Transport", seq, "", ""));
            return;
        }
        Matcher m = CLIENT_PORT.matcher(transport);
        boolean given = m.find();
        clientPort = given ? Integer.parseInt(m.group(1)) : OLD_DONGLE_PORT;
        ready = true;
        int ours = link.packetPort();
        String both = given && m.group(3) != null ? "-" + m.group(3) : "";
        reply(seq, "Session: 1;timeout=30\r\nTransport: RTP/AVP/UDP;unicast;client_port=" + clientPort + both
                + ";server_port=" + ours + (both.isEmpty() ? "" : "-" + (ours + 1)) + "\r\n");
    }

    private void play() throws Exception {
        paused = false;
        if (started) {
            video.keyFrame();
            return;
        }
        started = true;
        link.readTimeout(SILENCE_MS);
        video.start(mode, this::frame);
        if (audible) sound.start(this::samples);
        Thread alive = new Thread(this::keepAlive, "hdmi169-alive");
        alive.setDaemon(true);
        alive.start();
        listener.playing(mode);
    }

    private void keepAlive() {
        try {
            while (true) {
                synchronized (this) {
                    if (!closed) wait(KEEP_ALIVE_MS);
                    if (closed) return;
                }
                request(Step.OTHER, "GET_PARAMETER " + Rtsp.URL, "Session: 1\r\n", "");
            }
        } catch (Exception e) {
            close();
        }
    }

    private void frame(byte[] data, long ptsUs, boolean key) {
        if (data == null) {
            broken = !closed;
            close();
            return;
        }
        if (paused || closed) return;
        synchronized (muxer) {
            stream(muxer.packetize(data, ptsUs, System.nanoTime() / 1000, key));
        }
    }

    private void samples(byte[] pcm, long ptsUs) {
        if (paused || closed) return;
        synchronized (muxer) {
            stream(muxer.sound(pcm, ptsUs, System.nanoTime() / 1000));
        }
    }

    // Sending waits when the Wi-Fi can't keep up. A smaller picture arrives in time; a queue only makes it late.
    private void adapt(long now) {
        if (now - window < WINDOW_NS) return;
        window = now;
        int before = quality;
        if (stuck > TOO_STUCK_NS) {
            quality = Math.max(LOWEST, quality * 3 / 4);
            calm = 0;
        } else if (stuck > 0) {
            calm = 0;
        } else if (++calm >= CALM_WINDOWS) {
            quality = Math.min(100, quality + 10);
            calm = 0;
        }
        stuck = 0;
        if (quality != before) video.quality(quality);
    }

    private void stream(byte[] ts) {
        adapt(System.nanoTime());
        int size = TS_PER_RTP * TsMuxer.PACKET;
        for (int offset = 0, n = 1; offset < ts.length; offset += size, n++) {
            int length = Math.min(size, ts.length - offset);
            long time = System.nanoTime() / 1000 * 9 / 100;
            packet[0] = (byte) 0x80;
            packet[1] = (byte) (33 | (offset + length == ts.length ? 0x80 : 0));
            packet[2] = (byte) (sequence >> 8);
            packet[3] = (byte) sequence++;
            for (int i = 0; i < 4; i++) {
                packet[4 + i] = (byte) (time >> 24 - 8 * i);
                packet[8 + i] = (byte) (0xdeadbeef >> 24 - 8 * i);
            }
            System.arraycopy(ts, offset, packet, 12, length);
            long began = System.nanoTime();
            try {
                link.send(packet, 12 + length, clientPort);
                sendErrors = 0;
                long took = System.nanoTime() - began;
                if (took > STUCK_NS) stuck += took;
            } catch (IOException e) {
                stuck += TOO_STUCK_NS;
                if (++sendErrors > 500) frame(null, 0, false);
                return;
            }
            // A whole key frame at once overflows the display's buffer.
            if (n % BURST == 0) LockSupport.parkNanos(500_000);
        }
    }

    private void request(Step step, String line, String extra, String body) throws IOException {
        synchronized (this) {
            waiting.put(++cseq, step);
            send(Rtsp.build(line + " RTSP/1.0", cseq, extra, body));
        }
    }

    private void reply(int seq, String extra) throws IOException {
        send(Rtsp.build("RTSP/1.0 200 OK", seq, extra, ""));
    }

    private synchronized void send(byte[] message) throws IOException {
        link.write(message);
    }

    // Asks the display to hang up first; one that is cut off keeps showing the last picture for a while.
    void stop() {
        Thread goodbye = new Thread(() -> {
            boolean running;
            synchronized (this) {
                running = started && !closed;
                closed = closed || !running;
            }
            try {
                if (running) {
                    paused = true;
                    request(Step.OTHER, "SET_PARAMETER " + Rtsp.URL, "", "wfd_trigger_method: TEARDOWN\r\n");
                    synchronized (this) {
                        if (!closed) wait(700);
                    }
                }
            } catch (Exception ignored) {
            }
        }, "hdmi169-goodbye");
        goodbye.setDaemon(true);
        goodbye.start();
        Thread t = new Thread(() -> {
            try {
                goodbye.join(GOODBYE_MS);
            } catch (InterruptedException ignored) {
            }
            close();
        }, "hdmi169-stop");
        t.setDaemon(true);
        t.start();
    }

    // The link goes first: a message stuck on its way to the display holds this object's lock until then.
    private void close() {
        closed = true;
        try {
            link.close();
        } catch (IOException ignored) {
        }
        synchronized (this) {
            notifyAll();
        }
    }
}
