# Changelog

## v0.1.6-dev.2
- Fixed `ReelsOverlayLifter` detecting `bottom_sheet_container` as permanently open (switched to `layout_container_bottom_sheet`'s active sheet child) so Reels captions, UFI icons, and seekbar stay cleanly above the floating pill
- Added stock vertical centering compensation (`placePageMedia`) for `SimpleVideoLayout` and its cover when **Blur under Reels** is active, preventing shorter Reels from shifting downwards

## v0.1.6-dev.1
- Added **`dev` pre-release channel** with GitHub pre-release workflow (`v*-dev.*`) and automated `dev -> main` draft PR tracking
- Added **Bottom edge blur** toggle under **Melo Settings > Appearance > Liquid Glass navigation bar > Customize Liquid Glass** (ON by default) to turn the progressive blur band around the floating pill bar on or off
- Restored **Blur under Reels** (`GLASS_REELS_BLUR`): extends scrolling Reels cleanly beneath the floating pill bar instead of a black bottom bar, using translation-only `ReelsOverlayLifter` for captions, UFI, and seekbar (resets cleanly while comments or bottom sheets are open)

## v0.1.5
- Added **Swipe through a chat's photos and posts** and **Swipe through a chat's reels** (with full Instagram `458.0.0.58.163` compatibility)
- Kept Reels viewport & overlays completely native (`contentBehindBar = false` on Reels) for zero zoom, zero downward shift, untouched pause/mute buttons, and 120 FPS swiping
- Added **120 FPS GPU ambient video backdrop** in Glass Comments (`ShareGlassDrawable` RenderNode `LIGHTEN` compositor blur, with `SurfaceView` fallback)
- Added **Reels seekbar placement** options under **Appearance > Liquid Glass navigation bar > Customize Liquid Glass** (`0 dp`, `+4 dp`, `+8 dp` vertical offset and `Default`–`88 dp` touch height) + vertical swipe release in `ReelSeekTouch`
- Removed `"com.instagram.android"` package hardcodes across Liquid Glass resource lookups

## v0.1.4
- Fixed Notes custom text & bubble color Apply button and custom theme saving without requiring a prior Instagram preset selection

## v0.1.3
- Added Liquid Glass navigation bar, frosted headers, glass share & comments sheets, and **Find the reel you came from**
- Removed legacy `GlassBlur` implementation and updated credits/attribution

## v0.1.2
- Added **Hide Meta AI** patch across feed, search, DMs, stories, and reels
- Added Bubble Editor custom text/bubble color swatches and 120 FPS Glass navbar optimizations

## v0.1.1
- Fixed Instagram `458.0.0.58.163` media obfuscation compatibility, DM media saving, and Reels seekbar visibility
- Updated Melo app icon and branding assets

## v0.1.0
- Initial Instagram-only Melo patch suite combining Piko, HushGram, and community PR fixes
