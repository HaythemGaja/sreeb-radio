# Sreeb Radio v2.0 — ChatGPT Astra audit/redesign/from-zero + Karkar audit + install

## Crash confirmed (2026-12-19 02:19 EST, TV logcat)
ForegroundServiceDidNotStartInTimeException, PlaybackService, stack
Controller.startBackgroundService(MainActivity.kt:331) <- play <- maybeAutoplay
<- finishBoot. 8 crashes 01:58-02:06 EST. OptiPlex had been sleeping; SSH
worked after wake. Detail: CRASH-V15.md.

## Codex Astra run (his order, repeated 02:28 EST: review audit redesign build from zero)
- Workspace on OptiPlex ~/sreeb-radio-codex-zero: reference-v15 (crashing
  source, secrets scrubbed), reference-v2 (Karkar rewrite, scrubbed), empty zero/.
  Brief: audit both, redesign, build whole app from zero, full parity, same
  package/prefs, crash guards mandatory.
- Ran headless gpt-6.3-astra, exit 0, 82,043 tokens, not limit-blocked.
  (An earlier audit-only run stalled on stdin and was killed; rerun fixed.)
- Codex audit: v1.5 crash mechanism confirmed; v2 guard correct on successful
  path, residual risks: promotion failure logged but deadline not discharged,
  no addSession, notification ID handoff, repeated starts on demoted service
  don't rerun onCreate, prefs typed-read throws, unbounded artwork read,
  background-off stranded audio, weather section order, manifest non-TV.
  Full text: ~/workspace/sreeb-radio-zero/AUDIT.md.
- Codex from-zero build: ~/workspace/sreeb-radio-zero — canvas UI (960x540
  scaled Dial, explicit key regions), app-scoped controller, service promotes
  before session + re-promotes + addSession + own notification. 1,357 Kotlin
  lines, 11 tests. Karkar compiled locally: BUILD SUCCESSFUL, 11/11 pass.

## Karkar decision: ship v2 + Codex sound fixes merged (not zero build)
Why not zero: parity nominal/compressed (dialog search/setup, no a11y nodes,
3-hour weather, 2 history rows), canvas UI unproven vs image-4/frosted locks,
11 tests vs v2 55, v2 preserves v1.5 UI he saw at 4,671 lines feature depth.
Merged from Codex into v2:
1. Service: promotion failure -> stopSelf; re-promote every onStartCommand;
   addSession/removeSession; destroyed check; onUpdateNotification keeps own
   notification ID 41; onTaskRemoved stops when not playing.
2. Prefs: typed getters guarded, !! removed.
3. Artwork: bounded 2MB read.
4. Background off + stopped -> pause + stop service.
Rejected/deferred: zero canvas UI; manifest leanback-required/single launcher
(avoid churn); weather section-order (parser guarded; revisit if misbehaves).

## Build + install
- vc7/vn2.0, 55/55 tests, signer identical to v1.5, APK
  ~/workspace/your_files/Sreeb-Radio-v2.0.apk, rollbacks kept.
- Installed OptiPlex ADB streamed Success 2026-12-19 02:43 EST, not launched,
  no keys. Foreground DreamActivity untouched before/after.
  firstInstallTime unchanged 2026-12-18 20:27:44, data carried.
  /data 944MB free; box copies removed, disk 100% 1.0GB free, nothing deleted.
- Emulator not run: build-verified + installed, device-unproven.
- Zero build kept ~/workspace/sreeb-radio-zero reference. Gate back on.

## On-TV checks
Open, autoplay past 30s incl Zeno station; Home background + return;
double OK; Channel zap; wave; program+weather; Places A-Z; voice; favorite; ads.
