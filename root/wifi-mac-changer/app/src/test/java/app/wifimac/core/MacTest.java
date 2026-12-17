package app.wifimac.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.junit.Test;

public class MacTest {
    @Test
    public void parsesCommonForms() {
        assertEquals("02:1a:2b:3c:4d:5e", Mac.normalize("02:1A:2B:3C:4D:5E"));
        assertEquals("02:1a:2b:3c:4d:5e", Mac.normalize("02-1a-2b-3c-4d-5e"));
        assertEquals("02:1a:2b:3c:4d:5e", Mac.normalize(" 021a2b3c4d5e "));
        assertNull(Mac.normalize("02:1a:2b:3c:4d"));
        assertNull(Mac.normalize("zz:1a:2b:3c:4d:5e"));
        assertNull(Mac.normalize(null));
    }

    @Test
    public void customMustBeWhatAndroidAccepts() {
        assertNull(Mac.validateCustom("02:11:22:33:44:55"));
        assertNull(Mac.validateCustom("de:ad:be:ef:00:01"));
        assertNotNull("multicast", Mac.validateCustom("03:11:22:33:44:55"));
        assertNotNull("not locally administered", Mac.validateCustom("00:11:22:33:44:55"));
        assertNotNull("Android placeholder", Mac.validateCustom("02:00:00:00:00:00"));
        assertNotNull("broadcast", Mac.validateCustom("ff:ff:ff:ff:ff:ff"));
        assertNotNull(Mac.validateCustom("hello"));
    }

    @Test
    public void randomIsAlwaysValidAndVaries() {
        Random rng = new Random(42);
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            String m = Mac.random(rng);
            assertNull(m, Mac.validateCustom(m));
            seen.add(m);
        }
        assertTrue(seen.size() > 9_990);
        assertNotEquals(Mac.random(), Mac.random());
    }
}
