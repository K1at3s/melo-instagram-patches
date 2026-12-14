/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.patches.devFlags;

import java.util.Map;

/**
 * The "Local Instagram Plus" switch: forces the Aura / Instagram Plus gates on the device.
 * <p>
 * These are the master switches and the support/freemium gates from Meta's own catalog, plus
 * the entitlement boolean. Server-side entitlements can still refuse a benefit (the app asks
 * for data the account did not buy), so this only tests the client gates.
 * ponytail: flag ids are for IG 458; a new IG version may move or rename them.
 */
final class LocalPlus {
    private static final String[] ENABLED = {
            "123645::1", // ig_android_aura_stories_subscription_integration::has_access_to_ig_plus
            "107913::0", // story peeks: is_enabled
            "107913::12", "107913::22", "107913::25", "107913::26", "107913::27",
            "107913::28", "107913::29", "107913::30", "107913::31", // ...support per surface
            "107913::45", // story peeks: is_freemium_enabled
            "117726::0", // message peek: enabled
            "117726::2", // message peek: nux enabled
            "107820::0", // story viewer search
            "106589::0", "106589::4", "106589::12", // unlimited audience lists
            "107371::24", "107371::37", // super like (and its freemium gate)
            "119699::0", "119701::0", // silent post to profile / highlights
            "122692::0", // Plus bio font
            "125004", "125481::2", // Plus story and chat fonts
            "117741::0" // custom app icon
    };

    /** Gates that must read false for the features above to show without an upsell. */
    private static final String[] DISABLED = {
            "117726::1" // message peek: upsell enabled
    };

    /** Pairs of config id and value: generous local quotas so the freemium limits never bite. */
    private static final String[] LONG_FLAGS = {
            "106589::2", "100", // max_number_of_lists
            "107371::35", "100", "107371::36", "604800", // super like quota / window
            "107913::47", "100", "107913::48", "604800" // story peek quota / window
    };

    private LocalPlus() {
    }

    static void apply(Map<String, Boolean> booleans, Map<String, Long> longs) {
        for (String code : ENABLED) booleans.put(code, true);
        for (String code : DISABLED) booleans.put(code, false);
        for (int i = 0; i < LONG_FLAGS.length; i += 2) {
            longs.put(LONG_FLAGS[i], Long.parseLong(LONG_FLAGS[i + 1]));
        }
    }
}
