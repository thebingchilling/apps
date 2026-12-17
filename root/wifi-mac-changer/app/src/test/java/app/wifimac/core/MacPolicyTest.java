package app.wifimac.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MacPolicyTest {
    private static final String PLACEHOLDER = "02:00:00:00:00:00";
    private static final String STORED = "06:aa:bb:cc:dd:ee";

    @Test
    public void newlySavedNetworkGetsFreshRandom() {
        // Android stores the placeholder on a network it has just saved.
        assertEquals(MacPolicy.Action.NEW_RANDOM, MacPolicy.decide(PLACEHOLDER, false));
        assertEquals(MacPolicy.Action.NEW_RANDOM, MacPolicy.decide(null, false));
        assertEquals(MacPolicy.Action.NEW_RANDOM, MacPolicy.decide("garbage", false));
    }

    @Test
    public void savedNetworkKeepsItsMac() {
        assertEquals(MacPolicy.Action.KEEP_STORED, MacPolicy.decide(STORED, false));
    }

    @Test
    public void androidManagedNetworksAreLeftAlone() {
        assertEquals(MacPolicy.Action.ANDROID_DEFAULT, MacPolicy.decide(PLACEHOLDER, true));
        assertEquals(MacPolicy.Action.ANDROID_DEFAULT, MacPolicy.decide(STORED, true));
    }
}
