package app.wifimac.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ConfigTest {
    private static final String CAFE = "\"Cafe\"WPA_PSK";
    private static final String HOTEL = "\"Hotel\"NONE";

    @Test
    public void roundTrips() {
        Config c = Config.EMPTY
                .with(Rule.random(CAFE, "Cafe", 28))
                .with(Rule.custom(HOTEL, "Hotel", "06-AA-BB-CC-DD-EE"));
        Config back = Config.parse(c.toJson());
        assertEquals(2, back.rules().size());
        Rule cafe = back.find(CAFE);
        assertTrue(cafe.isRandom());
        assertEquals(28, cafe.rotateMinutes);
        Rule hotel = back.find(HOTEL);
        assertTrue(hotel.isCustom());
        assertEquals("06:aa:bb:cc:dd:ee", hotel.customMac);
        assertEquals(0, hotel.rotateMinutes);
    }

    @Test
    public void replaceAndRemove() {
        Config c = Config.EMPTY.with(Rule.random(CAFE, "Cafe", 0)).with(Rule.random(CAFE, "Cafe", 5));
        assertEquals(1, c.rules().size());
        assertEquals(5, c.find(CAFE).rotateMinutes);
        assertTrue(c.without(CAFE).isEmpty());
    }

    @Test
    public void damagedInputMeansDoLess() {
        assertSame(Config.EMPTY, Config.parse(null));
        assertSame(Config.EMPTY, Config.parse(""));
        assertSame(Config.EMPTY, Config.parse("not json"));
        assertSame(Config.EMPTY, Config.parse("{\"v\":99,\"networks\":[]}"));
        String mixed = "{\"v\":1,\"networks\":["
                + "{\"key\":\"a\",\"mode\":\"random\",\"rotate\":10},"
                + "{\"key\":\"b\",\"mode\":\"custom\",\"mac\":\"00:11:22:33:44:55\"},"
                + "{\"key\":\"c\",\"mode\":\"random\",\"rotate\":-4},"
                + "{\"key\":\"\",\"mode\":\"random\"},"
                + "{\"key\":\"d\",\"mode\":\"something\"},"
                + "42]}";
        Config c = Config.parse(mixed);
        assertEquals(1, c.rules().size());
        assertNotNull(c.find("a"));
        assertNull(c.find("b"));
        assertNull(c.find(null));
    }

    @Test
    public void ssidDisplay() {
        assertEquals("Cafe", Ssid.display("\"Cafe\""));
        assertEquals("deadbeef", Ssid.display("deadbeef"));
        assertEquals("", Ssid.display(null));
    }
}
