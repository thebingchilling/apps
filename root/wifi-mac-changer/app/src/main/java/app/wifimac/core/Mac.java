package app.wifimac.core;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.Random;

/** MAC address helpers. Pure Java so it can be unit tested off-device. */
public final class Mac {
    /** Android's "no MAC" placeholder. Android refuses to apply it, so we never produce it. */
    public static final String ANDROID_PLACEHOLDER = "02:00:00:00:00:00";

    private static final Random RNG = new SecureRandom();

    private Mac() {}

    /** Parses "aa:bb:cc:dd:ee:ff", "aa-bb-...", or "aabbccddeeff". Returns 6 bytes or null. */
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

    /** Lower-case, colon-separated form, or null if it doesn't parse. */
    public static String normalize(String s) {
        byte[] b = parse(s);
        return b == null ? null : format(b);
    }

    /**
     * Checks a MAC the user typed. Returns null if Android will accept it for a connection,
     * otherwise a short reason. Android only applies MACs that are unicast and locally
     * administered (see WifiConfiguration.isValidMacAddressForRandomization).
     */
    public static String validateCustom(String s) {
        byte[] b = parse(s);
        if (b == null) return "Not a MAC address (use aa:bb:cc:dd:ee:ff)";
        if ((b[0] & 0x01) != 0) return "Multicast address: first byte must be even";
        if ((b[0] & 0x02) == 0) {
            return "Must be locally administered: 2nd hex digit must be 2, 6, A or E";
        }
        if (format(b).equals(ANDROID_PLACEHOLDER)) return "02:00:00:00:00:00 is reserved by Android";
        return null;
    }

    public static boolean isValidCustom(String s) {
        return validateCustom(s) == null;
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
            b[0] = (byte) ((b[0] & 0xfc) | 0x02); // clear multicast bit, set locally administered bit
            s = format(b);
        } while (s.equals(ANDROID_PLACEHOLDER));
        return s;
    }
}
