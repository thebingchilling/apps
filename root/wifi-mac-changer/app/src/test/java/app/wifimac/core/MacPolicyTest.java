package app.wifimac.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MacPolicyTest {
    private static final String PLACEHOLDER = "02:00:00:00:00:00";
    private static final String STORED = "06:aa:bb:cc:dd:ee";

    @Test
    public void newlySavedNetworkGetsFreshRandom() {
        // Android stores the placeholder on a network it has just saved.
        assertEquals(MacPolicy.Action.NEW_RANDOM, MacPolicy.decide(PLACEHOLDER, 0, false));
        assertEquals(MacPolicy.Action.NEW_RANDOM, MacPolicy.decide(null, 0, false));
        assertEquals(MacPolicy.Action.NEW_RANDOM, MacPolicy.decide("garbage", 0, false));
    }

    @Test
    public void savedNetworkKeepsItsMac() {
        assertEquals(MacPolicy.Action.KEEP_STORED, MacPolicy.decide(STORED, 0, false));
    }

    @Test
    public void androidsOwnRefreshIsLeftAlone() {
        assertEquals(MacPolicy.Action.ANDROID_DEFAULT, MacPolicy.decide(STORED, 1, false));
        assertEquals(MacPolicy.Action.ANDROID_DEFAULT, MacPolicy.decide(PLACEHOLDER, 3, false));
    }

    @Test
    public void androidManagedNetworksAreLeftAlone() {
        assertEquals(MacPolicy.Action.ANDROID_DEFAULT, MacPolicy.decide(PLACEHOLDER, 0, true));
        assertEquals(MacPolicy.Action.ANDROID_DEFAULT, MacPolicy.decide(STORED, 0, true));
    }
}
