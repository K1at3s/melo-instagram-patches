# Credits & Contributors

Melo builds on open-source Morphe patches and community contributions under the **GNU General Public License v3.0** ([LICENSE](LICENSE), [NOTICE](NOTICE)).

## Upstream Projects
- **Piko** ([crimera/piko](https://github.com/crimera/piko)) — Core Instagram base (`458.0.0.58.163`), settings infrastructure, and 72 base patches.
- **HushGram** ([SysAdminDoc/HushGram](https://github.com/SysAdminDoc/HushGram)) — Feature reference and Morphe Instagram ecosystem improvements.
- **Morphe** ([MorpheApp/morphe-patches](https://github.com/MorpheApp/morphe-patches)) & **ReVanced** ([ReVanced/revanced-patches](https://gitlab.com/ReVanced/revanced-patches)) — Underlying patcher and shared foundations.

## Community PR Authors Ported to Melo

| Feature / Patch | PR Author | Upstream PR | Notes |
| :--- | :--- | :--- | :--- |
| **Deleted Messages Chat UI & Inline Retention** (`Save deleted messages` + `Show deleted messages in chat`) | [@kuntal-devrat](https://github.com/kuntal-devrat) | [crimera/piko#2539](https://github.com/crimera/piko/pull/2539) | Rebased onto IG `458.0.0.58.163`; fixed legacy 8-arg `upsertMessage` / `mergeRows` URL handling |
| **Fix story position** | [@SaintMusa](https://github.com/SaintMusa) | [crimera/piko#2438](https://github.com/crimera/piko/pull/2438) | Coalesced `OnPreDrawListener` per layout pass and added live runtime toggle restoration |
| **Rounded media corners in feed and story** (`Rounded story corners`, `Rounded corners on posts`, `Carousel peek`) | [@vippium](https://github.com/vippium) | [crimera/piko#2432](https://github.com/crimera/piko/pull/2432) | Fixed `Application` context resolution, `onActivityDestroyed` watcher cleanup, outline provider caching, control-flow safe return injection, and Settings Search registration |
| **Glass navigation bar** | [@Ramik4](https://github.com/Ramik4) | [crimera/piko#2545](https://github.com/crimera/piko/pull/2545) | Fixed vertical bar shifting when switching between Reels and other tabs by preserving floating pill insets/position across `FIXED_IN_FLOATING_POSITION` / `FIXED` transitions, fixed runtime toggle-off/registration, cached switch theme colors, and defaulted toggle to off |
| **Don't reply on comment tap** | HushGram contributors | [SysAdminDoc/HushGram](https://github.com/SysAdminDoc/HushGram) | Ported with CFG register-liveness checks (`freeLocalsAt`), pooled-string safe `"TAP_TO_REPLY"` lookup, live toggle off by default in Melo settings > Posts |
| **Keep a seek bar on Reels** | HushGram contributors | [SysAdminDoc/HushGram](https://github.com/SysAdminDoc/HushGram) | Ported with dynamic `458+` MobileConfig specifier discovery (fixing hardcoded `457` hex specifiers for `82799::41` / `82799::16`), timestamp label + eased progress, `ReelSeekTouch` button pass-through, photo-with-music support, and stale seek-target cleanup (`ReelSeekTarget`) |
| **Save chat photos and videos** | [@jizzy002](https://github.com/jizzy002) & HushGram contributors | [SysAdminDoc/HushGram#1040](https://github.com/SysAdminDoc/HushGram/pull/1040) | Adds native Save action in long-press menu for plain gallery photos & videos in DMs while explicitly excluding view-once / replayable visual media; adapted to use Melo's Redex-pooled string lookup & settings toggle (defaults off) |
| **Custom color for Notes text & bubble** | [@ViictorNunes](https://github.com/ViictorNunes) | [crimera/piko#2088](https://github.com/crimera/piko/pull/2088) | Rewritten for `458.0.0.58.163` with zero hardcoded obfuscated names, IDs, or constructor offsets; adds direct no-preset custom theme submission, scoped Note bubble preview, circular `Aa` & bubble swatches directly inside the Bubble Editor Compose pager, and color picker dialog |
| **Hide Meta AI** | HushGram contributors & Piko | [SysAdminDoc/HushGram](https://github.com/SysAdminDoc/HushGram) | Ported with zero `457`-specific hex constants or raw resource IDs alongside verified `458.0.0.58.163` MobileConfig flags (`HookFlags`), covering search, DMs, Home top bar, Reels menus, share sheet, profile Muse surfaces, Blend invites, feed units, stories, and restyle credits |
