package app.wifimac.core;

/**
 * The module's whole rule, kept apart from Android code so it can be unit tested.
 *
 * Android stores one random MAC on every saved network. Normally that MAC is worked out from
 * the network's name, so forgetting and rejoining gives the same one again. With this rule a
 * newly saved network gets a fresh random MAC instead, and keeps it while it stays saved.
 */
public final class MacPolicy {
    public enum Action {
        /** The network already has its MAC: keep it (what Android does anyway). */
        KEEP_STORED,
        /** Newly saved network (or one with no MAC yet): give it a fresh random MAC. */
        NEW_RANDOM,
        /** Leave the decision to Android, unchanged. */
        ANDROID_DEFAULT
    }

    private MacPolicy() {}

    /**
     * @param storedMac the MAC Android has stored for this network, or null
     * @param refreshSeed Android 16's own "refresh MAC" counter for the network (0 if unused
     *                    or not present on this Android version)
     * @param managedByAndroid true for networks the user didn't save themselves: Passpoint
     *                         (carrier Wi-Fi), app-suggested networks and app-requested
     *                         connections. Android re-creates those itself, so they're left
     *                         exactly as Android handles them.
     */
    public static Action decide(String storedMac, int refreshSeed, boolean managedByAndroid) {
        if (managedByAndroid) return Action.ANDROID_DEFAULT;
        // Android 16 QPR2 has its own "refresh MAC" feature that changes this counter. If it
        // has been used on this network, let Android pick the MAC exactly as it normally would.
        if (refreshSeed != 0) return Action.ANDROID_DEFAULT;
        if (Mac.isUsableRandom(storedMac)) return Action.KEEP_STORED;
        return Action.NEW_RANDOM;
    }
}
