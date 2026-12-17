package app.wifimac.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.junit.Test;

public class MacTest {
    @Test
    public void parsesCommonForms() {
        assertEquals("02:1a:2b:3c:4d:5e", Mac.format(Mac.parse("02:1A:2B:3C:4D:5E")));
        assertEquals("02:1a:2b:3c:4d:5e", Mac.format(Mac.parse("02-1a-2b-3c-4d-5e")));
        assertEquals("02:1a:2b:3c:4d:5e", Mac.format(Mac.parse(" 021a2b3c4d5e ")));
        assertNull(Mac.parse("02:1a:2b:3c:4d"));
        assertNull(Mac.parse("zz:1a:2b:3c:4d:5e"));
        assertNull(Mac.parse(null));
    }

    @Test
    public void usableMatchesAndroidsRule() {
        assertTrue(Mac.isUsableRandom("02:11:22:33:44:55"));
        assertTrue(Mac.isUsableRandom("de:ad:be:ef:00:01"));
        assertFalse("multicast", Mac.isUsableRandom("03:11:22:33:44:55"));
        assertFalse("not locally administered", Mac.isUsableRandom("00:11:22:33:44:55"));
        assertFalse("placeholder", Mac.isUsableRandom("02:00:00:00:00:00"));
        assertFalse("broadcast", Mac.isUsableRandom("ff:ff:ff:ff:ff:ff"));
        assertFalse(Mac.isUsableRandom(null));
        assertFalse(Mac.isUsableRandom("hello"));
    }

    @Test
    public void randomIsAlwaysUsableAndVaries() {
        Random rng = new Random(42);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String m = Mac.random(rng);
            assertTrue(m, Mac.isUsableRandom(m));
            seen.add(m);
        }
        assertTrue(seen.size() > 9_990);
        assertNotEquals(Mac.random(), Mac.random());
    }
}
