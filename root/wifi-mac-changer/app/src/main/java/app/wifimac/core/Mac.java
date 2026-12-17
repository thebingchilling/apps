package app.wifimac.core;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Random;

/** MAC address helpers. Pure Java so they can be unit tested off-device. */
public final class Mac {
    /** Android's "no MAC yet" placeholder, stored on a network that has just been saved. */
    public static final String ANDROID_PLACEHOLDER = "02:00:00:00:00:00";

    private static final Random RNG = new SecureRandom();

    private Mac() {}

    /** Parses "aa:bb:cc:dd:ee:ff" (also with '-' or no separators). Returns 6 bytes or null. */
    public static byte[] parse(String s) {
        if (s == null) return null;
        String hex = s.trim().replace(":", "").replace("-", "");
        if (hex.length() != 12) return null;
        byte[] out = new byte[6];
        for (int i = 0; i < 6; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) return null;
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static String format(byte[] b) {
        StringBuilder sb = new StringBuilder(17);
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(':');
            sb.append(String.format(Locale.ROOT, "%02x", b[i] & 0xff));
        }
        return sb.toString();
    }

    /**
     * True if Android would use this as a random MAC: unicast, locally administered, and not
     * the placeholder (same rule as WifiConfiguration.isValidMacAddressForRandomization).
     */
    public static boolean isUsableRandom(String s) {
        byte[] b = parse(s);
        if (b == null) return false;
        if ((b[0] & 0x01) != 0) return false; // multicast
        if ((b[0] & 0x02) == 0) return false; // not locally administered
        return !format(b).equals(ANDROID_PLACEHOLDER);
    }

    /** A random unicast, locally administered MAC that Android will accept. */
    public static String random() {
        return random(RNG);
    }

    public static String random(Random rng) {
        byte[] b = new byte[6];
        String s;
        do {
            rng.nextBytes(b);
            b[0] = (byte) ((b[0] & 0xfc) | 0x02); // unicast + locally administered
            s = format(b);
        } while (s.equals(ANDROID_PLACEHOLDER));
        return s;
    }
}
