package app.wifimac.core;

import org.json.JSONException;
import org.json.JSONObject;

/** What to do for one saved Wi-Fi network. Immutable. */
public final class Rule {
    public static final String MODE_RANDOM = "random";
    public static final String MODE_CUSTOM = "custom";

    public static final int MAX_ROTATE_MINUTES = 24 * 60;

    /** Android's network key (WifiConfiguration.getKey(): SSID plus security type). */
    public final String key;
    /** Display name only. */
    public final String ssid;
    public final String mode;
    /** Normalized custom MAC; empty unless mode is custom. */
    public final String customMac;
    /** Minutes between automatic rotations; 0 = never. Only used in random mode. */
    public final int rotateMinutes;

    public Rule(String key, String ssid, String mode, String customMac, int rotateMinutes) {
        this.key = key;
        this.ssid = ssid == null ? "" : ssid;
        this.mode = mode;
        this.customMac = customMac == null ? "" : customMac;
        this.rotateMinutes = rotateMinutes;
    }

    public static Rule random(String key, String ssid, int rotateMinutes) {
        return new Rule(key, ssid, MODE_RANDOM, "", rotateMinutes);
    }

    public static Rule custom(String key, String ssid, String mac) {
        return new Rule(key, ssid, MODE_CUSTOM, Mac.normalize(mac), 0);
    }

    public boolean isRandom() {
        return MODE_RANDOM.equals(mode);
    }

    public boolean isCustom() {
        return MODE_CUSTOM.equals(mode);
    }

    /** Null if this rule is safe to act on, otherwise why not. */
    public String problem() {
        if (key == null || key.isEmpty() || key.length() > 600) return "bad network key";
        if (isRandom()) {
            if (rotateMinutes < 0 || rotateMinutes > MAX_ROTATE_MINUTES) return "bad rotate interval";
            return null;
        }
        if (isCustom()) return Mac.validateCustom(customMac);
        return "unknown mode";
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("key", key);
        o.put("ssid", ssid);
        o.put("mode", mode);
        if (isCustom()) o.put("mac", customMac);
        if (rotateMinutes > 0) o.put("rotate", rotateMinutes);
        return o;
    }

    /** Returns null for anything malformed, so bad input is dropped rather than acted on. */
    static Rule fromJson(JSONObject o) {
        if (o == null) return null;
        String mode = o.optString("mode", "");
        Rule r;
        if (MODE_RANDOM.equals(mode)) {
            r = new Rule(o.optString("key", ""), o.optString("ssid", ""), mode, "",
                    o.optInt("rotate", 0));
        } else if (MODE_CUSTOM.equals(mode)) {
            String mac = Mac.normalize(o.optString("mac", ""));
            if (mac == null) return null;
            r = new Rule(o.optString("key", ""), o.optString("ssid", ""), mode, mac, 0);
        } else {
            return null;
        }
        return r.problem() == null ? r : null;
    }
}
