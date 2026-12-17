package app.wifimac.core;

/** Display helpers for SSIDs as Android stores them. */
public final class Ssid {
    private Ssid() {}

    /** Android quotes UTF-8 SSIDs ("Cafe") and leaves hex SSIDs bare; strip the quotes. */
    public static String display(String raw) {
        if (raw == null) return "";
        if (raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            return raw.substring(1, raw.length() - 1);
        }
        return raw;
    }
}
