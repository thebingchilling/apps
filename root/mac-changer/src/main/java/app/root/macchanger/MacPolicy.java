package app.root.macchanger;

public final class MacPolicy {
    public enum Action {
        KEEP_STORED,
        NEW_RANDOM,
        ANDROID_DEFAULT
    }

    private MacPolicy() {}

    // managedByAndroid: Passpoint, app-suggested and app-requested networks, which Android re-creates itself.
    public static Action decide(String storedMac, boolean managedByAndroid) {
        if (managedByAndroid) return Action.ANDROID_DEFAULT;
        if (Mac.isUsableRandom(storedMac)) return Action.KEEP_STORED;
        return Action.NEW_RANDOM;
    }
}
