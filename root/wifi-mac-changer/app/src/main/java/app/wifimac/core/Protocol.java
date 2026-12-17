package app.wifimac.core;

/**
 * The private channel between the app and the hook running in the system process.
 * Both directions require {@link #PERMISSION}, a signature permission only this app holds
 * (the system process passes every permission check).
 */
public final class Protocol {
    private Protocol() {}

    public static final String APP_PACKAGE = "app.wifimac";
    public static final String PERMISSION = APP_PACKAGE + ".permission.CONTROL";

    /** Remote preferences group (stored by Vector) and key holding Config JSON. */
    public static final String PREFS_GROUP = "main";
    public static final String KEY_CONFIG = "config";

    /** App -> system. */
    public static final String ACTION_COMMAND = APP_PACKAGE + ".action.COMMAND";
    /** System -> app. */
    public static final String ACTION_STATUS = APP_PACKAGE + ".action.STATUS";

    public static final String EXTRA_CMD = "cmd";
    public static final String CMD_STATUS = "status";
    public static final String CMD_CONFIG = "config";
    public static final String CMD_ROTATE = "rotate";
    public static final String CMD_RESET_ERRORS = "reset_errors";
    public static final String EXTRA_CONFIG = "config";

    // Status extras
    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_DETAIL = "detail";
    public static final String EXTRA_FRAMEWORK = "framework";
    public static final String EXTRA_ERRORS = "errors";
    public static final String EXTRA_APPLIED_COUNT = "applied";
    public static final String EXTRA_NET_KEY = "net_key";
    public static final String EXTRA_NET_SSID = "net_ssid";
    public static final String EXTRA_NET_MAC = "net_mac";
    public static final String EXTRA_NEXT_ROTATE = "next_rotate";
    public static final String EXTRA_LAST_CHANGES = "last_changes";
    public static final String EXTRA_CONFIG_RULES = "config_rules";

    /** Hooks are in place and working. */
    public static final String STATE_READY = "ready";
    /** The Wi-Fi code on this ROM doesn't match; the module does nothing. */
    public static final String STATE_UNSUPPORTED = "unsupported";
    /** Stopped itself after repeated errors; Android's normal behaviour is back. */
    public static final String STATE_STOPPED = "stopped";
    /** Loaded, still waiting for Android's Wi-Fi service to start. */
    public static final String STATE_WAITING = "waiting";

    /** Stop after this many errors inside the hook. */
    public static final int MAX_ERRORS = 3;
}
