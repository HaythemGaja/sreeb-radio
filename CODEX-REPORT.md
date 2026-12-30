# Sreeb Radio v1.0 defect pass

Evidence uses pre-edit lines. Kotlin files are under `app/src/main/java/com/mizan/sreebradio`. Tests are in `app/src/test/java/com/mizan/sreebradio/RadioTest.kt`.

**23 JVM tests passed** (16 existing, 7 new). Ran the cached Kotlin compiler on Model.kt and RadioTest.kt only, then JUnitCore on RadioTest and PlacesTest. No Gradle or app build. TV checks below are manual regression cases, not executed. JVM tests do not exercise Android lifecycle, Compose, SharedPreferences, network timing or Media3 callbacks.

## 1. Places and Back

- MainActivity.kt:208–211, 246–254, 270–272, 679–684 reused the previous level and changed the rail even in a picker. Leaving stations via the rail could reopen the picker on a station list. Picker rail actions also bypassed Setup. Reset navigation on entry and selection, keep the underlying rail until a station list opens and omit the picker rail. Model.kt:279–282 now clears stale city and All state on Back. Tests include pickerStartsClean and breadcrumbAndBackStack. TV check — leave stations via Home, pick from Settings and Setup separately, verify both selection and cancellation return to the caller.
- Model.kt:33–36 always queried US stations even after choosing Libya. Persist the selected country code, use the chosen region or curated query and isolate Local caches. MainActivity.kt:175,258 also mapped distinct non-Latin names to identical cache files. Use distinct keys. Test localUsesPickedPlace. TV check — change Local from Bloomington to Tripoli and repeat offline.

## 2. Filter and search races

MainActivity.kt:146–159,171–184,256–268 checked category and rail, only country for cities, and nothing for searches. A slow A could win after A → B → A or replace search playback. Cancel superseded jobs, clear the list and queue together, label results with the submitted text and keep search and place lists distinct from category selection. Net.kt:43–46 checks cancellation before more queries and cache writes. TV check — delay the first response in each sequence, including two cities in one country and two searches. Verify title, rows, loading indicator and Next after the old response arrives.

## 3. OK, queue and highlight

Nothing found in OK dispatch or UUID highlighting (MainActivity.kt:408,506–518,813). Model.kt:164–170 treated an absent playing station as row zero, so Next skipped it. MainActivity.kt:191–194 also inserted an unrelated autoplay station. Keep the queue identical to the visible filter and use an unselected cursor for absent playback. Tests outsideFilterStartsAtBoundary and queueZapWraps. TV check — OK a middle row, verify highlight, switch to a disjoint category and try Next and Prev independently.

## 4. D-pad and Settings

MainActivity.kt:472–480,577–591,614–637 used fixed rows and columns that could consume all space before Search, lower Settings rows or setup actions. Scroll the controls and Settings, and reserve the setup footer. At 622–625 preference writes did not update the displayed selection. Use observable selection. At 730–732,758–760,771–773 filtered rows could steal typing focus and All had no initial focus request. Guard focus during filtering and request focus for All. Nothing else found in the rail, pills, station rows or search controls. TV check — at 960 × 540 dp traverse all seven Settings rows and Back, all six stage buttons, every setup step including Skip, and type a multi-character Places filter.

## 5. Dead streams

Model.kt:164–176 carried failures between lists. MainActivity.kt:95–109 keyed errors by mutable current station and time, suppressing immediate retries and potentially advancing twice. Player.kt:47–60 reported READY before actual playback and routed ENDED through the same failure path. Defer advancement, accept one failure per attempt, invalidate pending advances on new playback and clear failures on list change or explicit retry. Chose five seconds of sustained playback before automatic success reset so short streams cannot continually reset the bound. MainActivity.kt:107–122 also immediately erased the failure message. Set it after starting the next station. Tests duplicateEndAndRetry, failuresStayInTheirQueue and existing queue failure tests. TV check — alternate immediate EOF and errors, verify one pass and stop, then retry immediately.

## 6. Setup and autoplay

MainActivity.kt:69,147,283–288 unconditionally loaded Home over first-run Setup. At 157,185–194 autoplay waited for network completion and could restart manual playback or restore a hidden station. Respect initial Setup, try the saved visible station immediately and consume autoplay on manual play. Nothing found in the Skip write itself (274–276,635 and Net.kt:73). Test relaunchHonorsHiddenAndKeepsFilter. TV check — clean launch, Skip, relaunch offline with autoplay on and off, then manually play before refresh finishes.

## 7. One player

AndroidManifest.xml:9–10 allowed another activity instance, each constructing a player (MainActivity.kt:92,285). Use singleTask for repeat launches. Release already existed at 289, but the controller scope at 90 could resume after destruction. Cancel it before release. TV check — launch twice during playback and destroy during a pending refresh. Verify one audio stream and no playback after destruction.

## 8. Crashes and I/O

- MainActivity.kt:729,758,770 used potentially duplicate country and city keys. Deduplicate parsed rows and remove the sentinel string key for All. Test uniquePlacesKeys.
- MainActivity.kt:149,259 and Net.kt:65–68 read cache files on the UI thread. Move reads to IO. MainActivity.kt:321–333 shared an unsynchronized logo map across IO and UI threads. Synchronize access. TV check — rapidly scroll and switch cached lists under StrictMode. Nothing further found in null or index handling.

## Library persistence

Nothing found in favorite, recent or hidden preference writes and reads (Net.kt:79–87). Existing encodeRoundTrip, favoritesToggleAndRecent and visibleAndMerge cover model behavior. MainActivity.kt:137–142,518,569 left hidden search rows playable and could skip the successor or keep playing the last hidden row. Remove hidden results immediately, play the successor or stop. At 588 clearing Recent left its displayed queue intact. Refresh it when active. TV check — favorite and play, hide via search, clear Recent, relaunch and verify visibility, then unhide and verify the favorite returns.

## Karkar audit (2026-12-18 23:21 EST run)
Codex ran (not limit-blocked; 46,713 tokens). Diff audited line-by-line against
installed v1.0 source; all Codex fixes kept, none rejected — each maps to a
user-hittable defect or a harmless guard (duplicate lazy keys, synchronized
logo cache, IO cache reads). Small additions by Karkar: paused stream error no
longer auto-advances; Places country/city loads are cancellable jobs (no stale
city list); hide message survives successor playback; unhide-all stays in
Settings; Languages/Followed/Categories edited from Settings return to Settings
(Back and Done), instead of forcing Home.
Proof: `./gradlew testDebugUnitTest assembleDebug` BUILD SUCCESSFUL, 23/23
tests. Source now differs from installed v1.0; versionCode/versionName left at
1 / 1.0, nothing installed or pushed — queued for Haythem's build decision.
