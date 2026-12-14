package app.morphe.extension.instagram.patches.devFlags;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class LocalPlusTest {
    @Test
    public void applyForcesPlusGatesAndQuotas() {
        Map<String, Boolean> booleans = new HashMap<>();
        Map<String, Long> longs = new HashMap<>();

        LocalPlus.apply(booleans, longs);

        assertEquals(Boolean.TRUE, booleans.get("123645::1")); // has_access_to_ig_plus
        assertEquals(Boolean.TRUE, booleans.get("107913::0")); // story peeks
        assertEquals(Boolean.TRUE, booleans.get("117726::0")); // message peek
        assertEquals(Boolean.FALSE, booleans.get("117726::1")); // message peek upsell off
        assertEquals(Long.valueOf(100), longs.get("106589::2"));
    }
}
