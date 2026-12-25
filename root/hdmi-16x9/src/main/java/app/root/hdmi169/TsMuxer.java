package app.root.hdmi169;

import java.util.Arrays;

// H.264 and plain 48 kHz stereo in an MPEG transport stream, laid out the way Android's own Wi-Fi display source did it.
final class TsMuxer {
    static final int PACKET = 188;
    static final int PID_PMT = 0x100;
    static final int PID_PCR = 0x1000;
    static final int PID_VIDEO = 0x1011;
    static final int PID_SOUND = 0x1100;
    private static final int PES_HEADER = 14;
    private static final int SOUND_ENTRY = 9;
    private static final long TABLES_EVERY_US = 50_000;
    // Capturing and encoding take time: without this the TV gets everything after it was due, and may drop or stutter it.
    private static final long LEAD_US = 150_000;

    private final boolean withSound;
    private int tables;
    private int video;
    private int sound;
    private long lastTables = -TABLES_EVERY_US;
    private final byte[] profile = {0x42, (byte) 0xc0, 0x28};
    private byte[] out;
    private int at;

    TsMuxer(boolean withSound) {
        this.withSound = withSound;
    }

    byte[] sound(byte[] samples, long ptsUs, long nowUs) {
        int first = Math.min(samples.length, PACKET - 4 - PES_HEADER);
        open(1 + (samples.length - first + PACKET - 5) / (PACKET - 4), nowUs, false);
        pes(PID_SOUND, 0xbd, samples, first, ptsUs);
        return out;
    }

    byte[] packetize(byte[] frame, long ptsUs, long nowUs, boolean key) {
        if (key) readProfile(frame);
        int first = Math.min(frame.length, PACKET - 4 - PES_HEADER);
        open(1 + (frame.length - first + PACKET - 5) / (PACKET - 4), nowUs, key);
        pes(PID_VIDEO, 0xe0, frame, first, ptsUs);
        return out;
    }

    // The clock goes out with the sound too: a still picture sends nothing, and the TV can't play sound without it.
    private void open(int count, long nowUs, boolean key) {
        boolean withTables = key || nowUs - lastTables >= TABLES_EVERY_US;
        out = new byte[(count + (withTables ? 3 : 0)) * PACKET];
        at = 0;
        if (!withTables) return;
        lastTables = nowUs;
        tables = tables + 1 & 15;
        section(0, new byte[] {0, (byte) 0xb0, 0x0d, 0, 0, (byte) 0xc3, 0, 0, 0, 1,
                (byte) (0xe0 | PID_PMT >> 8), (byte) PID_PMT});
        byte[] streams = {2, (byte) 0xb0, 28, 0, 1, (byte) 0xc3, 0, 0,
                (byte) (0xe0 | PID_PCR >> 8), (byte) PID_PCR, (byte) 0xf0, 0,
                0x1b, (byte) (0xe0 | PID_VIDEO >> 8), (byte) PID_VIDEO, (byte) 0xf0, 10,
                40, 4, profile[0], profile[1], profile[2], 0x3f, 42, 2, 0x7e, 0x1f,
                (byte) 0x83, (byte) (0xe0 | PID_SOUND >> 8), (byte) PID_SOUND, (byte) 0xf0, 4, (byte) 0x83, 2, 0x46, 0x2f};
        if (withSound) streams[2] += SOUND_ENTRY;
        section(PID_PMT, withSound ? streams : Arrays.copyOf(streams, streams.length - SOUND_ENTRY));
        clock(nowUs);
    }

    private void pes(int pid, int stream, byte[] frame, int first, long ptsUs) {
        int size = frame.length + 8;
        long pts = (ptsUs + LEAD_US) * 9 / 100;
        header(pid, true, PACKET - 4 - PES_HEADER - first);
        // A video PES that doesn't fit the 16-bit length says 0.
        put(0, 0, 1, stream, size > 0xffff ? 0 : size >> 8, size > 0xffff ? 0 : size, 0x84, 0x80, 5,
                (int) (0x21 | (pts >> 30 & 7) << 1), (int) (pts >> 22), (int) (pts >> 14 & 0xfe | 1),
                (int) (pts >> 7), (int) (pts << 1 & 0xfe | 1));
        copy(frame, 0, first);
        for (int done = first; done < frame.length; ) {
            int n = Math.min(frame.length - done, PACKET - 4);
            header(pid, false, PACKET - 4 - n);
            copy(frame, done, n);
            done += n;
        }
    }

    private void header(int pid, boolean start, int stuffing) {
        int count = pid == PID_VIDEO ? video++ : sound++;
        put(0x47, (start ? 0x40 : 0) | pid >> 8, pid, (stuffing > 0 ? 0x30 : 0x10) | count & 15);
        if (stuffing == 0) return;
        put(stuffing - 1);
        if (stuffing > 1) put(0);
        for (int i = 2; i < stuffing; i++) put(0xff);
    }

    private void section(int pid, byte[] table) {
        put(0x47, 0x40 | pid >> 8, pid, 0x10 | tables, 0);
        copy(table, 0, table.length);
        int crc = crc(table, 0, table.length);
        put(crc >> 24, crc >> 16, crc >> 8, crc);
        fill();
    }

    private void clock(long nowUs) {
        long base = nowUs * 27 / 300;
        int extension = (int) (nowUs * 27 % 300);
        put(0x47, 0x40 | PID_PCR >> 8, PID_PCR, 0x20, 0xb7, 0x10, (int) (base >> 25), (int) (base >> 17),
                (int) (base >> 9), (int) (base >> 1), (int) (base << 7 & 0x80) | 0x7e | extension >> 8, extension);
        fill();
    }

    private void fill() {
        while (at % PACKET != 0) put(0xff);
    }

    private void put(int... bytes) {
        for (int b : bytes) out[at++] = (byte) b;
    }

    private void copy(byte[] from, int offset, int length) {
        System.arraycopy(from, offset, out, at, length);
        at += length;
    }

    private void readProfile(byte[] frame) {
        for (int i = 0; i + 6 < frame.length; i++) {
            if (frame[i] == 0 && frame[i + 1] == 0 && frame[i + 2] == 1 && (frame[i + 3] & 0x1f) == 7) {
                System.arraycopy(frame, i + 4, profile, 0, 3);
                return;
            }
        }
    }

    static int crc(byte[] data, int offset, int length) {
        int crc = -1;
        for (int i = offset; i < offset + length; i++) {
            crc ^= data[i] << 24;
            for (int bit = 0; bit < 8; bit++) crc = crc << 1 ^ (crc < 0 ? 0x04c11db7 : 0);
        }
        return crc;
    }
}
