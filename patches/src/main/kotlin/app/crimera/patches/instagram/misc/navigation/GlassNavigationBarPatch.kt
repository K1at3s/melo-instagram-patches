/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 * Ported & fixed for Melo from crimera/piko#2545 by Ramik4.
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.crimera.patches.instagram.misc.navigation

import app.crimera.patches.instagram.misc.hookFlags.hookFlagsPatch
import app.crimera.patches.instagram.misc.settings.settingsPatch
import app.crimera.patches.instagram.utils.Constants.COMPATIBILITY_INSTAGRAM
import app.crimera.patches.instagram.utils.addFlags
import app.crimera.patches.instagram.utils.enableSettings
import app.morphe.patcher.patch.patch

/**
 * The glass itself is drawn by the extension, which finds the tab bar by resource id at runtime.
 * The patch turns on Instagram's bottom edge-to-edge layout (and optionally its floating tab
 * bar) when enabled in Melo settings, and registers the extension during settings load.
 */
@Suppress("unused")
val glassNavigationBarPatch =
    patch(
        name = "Glass navigation bar",
        description = "Gives the bottom navigation bar a translucent, blurred glass look with an optional floating style. Enable in Melo settings > Appearance.",
        default = true,
    ) {
        compatibleWith(COMPATIBILITY_INSTAGRAM)
        dependsOn(settingsPatch, hookFlagsPatch)

        execute {
            enableSettings("glassNavigationBar")
            addFlags("glassNavigationBarFlags")
        }
    }
