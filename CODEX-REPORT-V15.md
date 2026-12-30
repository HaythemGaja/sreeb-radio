# Sreeb Radio v1.5 — Codex (ChatGPT Astra) pass + Karkar audit

Order (Haythem, 2026-12-19 01:42 EST): "bulid and use chatgpt astra to review
and improve modernize the look, navigate and setting, prep chatgpt".
Brief: `codex-brief-v15.txt` (copy kept in workspace). Snapshot sent to
OptiPlex `~/sreeb-radio-codex-v15`: source only (260K), keystore/APKs/build
outputs excluded, signing passwords scrubbed to EXCLUDED, scanned before
transfer. OptiPlex disk 100% full (814MB free) — nothing of Haythem's deleted.
Codex CLI 0.179.0, model gpt-6.3-astra, `codex exec --skip-git-repo-check
-s workspace-write`, ran ~3 min, 42,957 tokens, not limit-blocked.

## Audit verdict: all Codex changes kept, none rejected

Diff was 3 files (MainActivity.kt, Model.kt, RadioTest.kt), audited
line-by-line against the pre-edit snapshot. No invented APIs, no new
dependencies/permissions, no dropped settings/features.

Kept:
- **Navigation/fullscreen focus fix**: App composes only the active surface
  (fullscreen replaces Home/Places instead of overlaying focusable tiles);
  `playerFocus` requests Pause focus with frame retries; Back/Minimize set
  pending BAR focus; Search returns to typed search; pending-focus
  destination replaces replayable tick counters; bar Down uses grid
  scroll-before-focus; Places country/city restore scrolls before focus;
  setup first-choice focus, single Done button in Settings setup.
- **Look**: 3dp light-gold focus rings on bar/fullscreen controls (primary
  button glass when focused), reduced glass zoom, tile badges side-by-side
  (status/Ads/favorite no longer stack-overflow the 126dp tile), wider rail
  (174dp) with one-line labels, bar +4dp, screensaver hint contrast/size.
- **Settings**: grouped under Your stations / Playback and display / Station
  history and visibility / Setup; first row focused on entry; values wrap
  and show in gold; "Run setup again" added; screensaver delay cycles
  15→30→60→120→Off (`nextSaverDelay`, default stays 30); all 11 original
  rows verified present.
- **Tests**: +3 (entry-focus priority, bar entry, saver delay cycle) = 42.
- **Queue review notes adopted**: single player ownership across
  activity/service (shared Controller holder, activity destroy no longer
  releases while playing), wave smoothing cleared on station switch and
  decays on pause/mute, program history dedupes + rejects stale-station
  metadata, no invented schedule.

Watch items (unproven until on TV): replacing browsing composition resets
local scroll positions; Places-bar entry focuses Pause first (Down to tiles);
Settings/setup initial `requestFocus` timing.

## Added after the brief was sent (Karkar, same build)

- Double OK fullscreen toggle (playing tile/bar Pause → fullscreen,
  fullscreen Pause → tiles; single toggle delayed past the 400ms window and
  cancelled on double, so no pause flicker; hold-OK favorite unchanged).
- Remote gestures: hold ←/→ zap (bar/fullscreen/playing tile), hold ↑ =
  fullscreen, hold ↓ in fullscreen = tiles, double Back on Home backgrounds
  app with playback, hold Play/Pause or double media-Next = skip ad/Ad.
  First direction press still navigates normally; repeats are consumed in
  gesture contexts so focus doesn't run away. Listed in Settings.
- Channel Up/Down zap everywhere incl. screensaver (zap + stay in
  screensaver, station name updates; any other key still exits) and via
  media-session button callback in background if system delivers them.
- Background playback: Media3 MediaSessionService (media3-session 1.4.1)
  + notification, shared single player, remote media keys, Settings toggle.
- Bigger/slower real soundwave (attack/release smoothing, half-rate history,
  larger bar/fullscreen/screensaver/tile waves).
- Full-screen program panel: Now / Before from observed ICY metadata
  (persisted, deduped), Schedule honest line + station homepage where known
  (Station.homepage now parsed; legacy cache decode compatible).
- Weather °C/°F: Open-Meteo forecast+geocoding (free, no key), place from
  setup/Settings (Bloomington default, known coords + geocode cache),
  cached with timestamp, offline keeps last cached; rail + screensaver
  compact, fullscreen weather card (current, next hours, today/tomorrow
  hi-lo/condition/precip), both units always, primary-unit Settings toggle
  (°F default), drawn weather icons.

## Build/install proof

49/49 unit tests, vc6/vn1.5, APK 12MB, signer SHA-256 identical to v1.4,
no RECORD_AUDIO. Installed on Onn via OptiPlex ADB streamed install Success,
not launched, no key events, SmartTube foreground untouched before/after,
firstInstallTime unchanged (data carried), /data 938MB free after.
Emulator not run (OptiPlex disk 100% full) — build-verified + installed,
device-unproven; Haythem's opening is first proof.
