package app.root.hdmi169;

import java.io.IOException;

final class VideoMode {
    static final int PROFILE_BASELINE = 1;
    static final int PROFILE_HIGH = 2;
    static final int LEVEL_3_1 = 1;
    static final int LEVEL_3_2 = 2;
    static final int LEVEL_4 = 4;
    static final int LEVEL_4_2 = 16;
    // Position in the standard's list of TV formats, width, height, frames per second, level needed. Smooth before sharp.
    private static final int[][] MODES = {
            {8, 1920, 1080, 60, LEVEL_4_2}, {6, 1280, 720, 60, LEVEL_3_2}, {7, 1920, 1080, 30, LEVEL_4},
            {5, 1280, 720, 30, LEVEL_3_1}, {0, 640, 480, 60, LEVEL_3_1}};

    final int width;
    final int height;
    final int fps;
    final int level;
    final int profile;
    private final int index;

    private VideoMode(int[] mode, int profile) {
        index = mode[0];
        width = mode[1];
        height = mode[2];
        fps = mode[3];
        level = mode[4];
        this.profile = profile;
    }

    static VideoMode choose(String offered, boolean fullHd60) throws IOException {
        if (offered == null || offered.startsWith("none")) throw new IOException("the display takes no video");
        String[] fields = offered.split("[\\s,]+");
        VideoMode best = null;
        try {
            for (int[] mode : MODES) {
                if (mode[4] == LEVEL_4_2 && !fullHd60) continue;
                // Two fields for the display itself, then eleven for each profile it takes.
                for (int i = 2; i + 4 < fields.length; i += 11) {
                    int profile = Integer.parseInt(fields[i], 16);
                    int level = Integer.parseInt(fields[i + 1], 16);
                    long formats = Long.parseLong(fields[i + 2], 16);
                    if ((formats >> mode[0] & 1) == 0 || level < mode[4]) continue;
                    if ((profile & PROFILE_BASELINE) != 0) return new VideoMode(mode, PROFILE_BASELINE);
                    if ((profile & PROFILE_HIGH) != 0 && best == null) best = new VideoMode(mode, PROFILE_HIGH);
                }
                if (best != null) return best;
            }
        } catch (NumberFormatException e) {
            throw new IOException("unreadable video formats");
        }
        throw new IOException("no video format in common");
    }

    String spec() {
        return String.format(java.util.Locale.ROOT, "%02X 00 %02X %02X %08X 00000000 00000000 00 0000 0000 00 none none",
                index << 3, profile, level, 1 << index);
    }
}
