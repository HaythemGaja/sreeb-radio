# Sreeb Radio v1.5 crash — evidence status

- App: com.mizan.sreebradio v1.5 (vc6), installed on Onn 2026-12-19 01:55 EST, not launched by builder, emulator unproven.
- Owner report: crashes on his Onn, reported 2026-12-19 02:03 EST. No stack trace supplied yet.
- Crash evidence pull: NOT OBTAINED from this (background/subagent) session. ADB to the Onn
  (10.0.0.156:5555) is only reachable via the OptiPlex, and SSH to the OptiPlex is blocked
  from this session (known background-session restriction, AGENTS.md: egress proxy refuses
  CONNECT to port 22 during background preparation; same recipe works from main chat).

## SSH attempts (recipe from AGENTS.md)
Command: `ssh -i /home/hatch/.ssh/id_ed25519 -o IdentitiesOnly=yes -o UserKnownHostsFile=/home/hatch/.ssh/known_hosts -o ProxyCommand="nc -X connect -x hatch-egress-proxy:3130 %h %p" hay1@100.98.134.1`
4 attempts spaced ~20-60s apart, 2026-12-19 ~02:04-02:07 EST, all identical:
```
nc: proxy read: Broken pipe
Connection closed by UNKNOWN port 65535
```
(exit 255; verbose run shows failure at kex_exchange_identification, before auth — proxy
closes the CONNECT, consistent with the documented background-session block, not a key/host issue.)
This does NOT prove the tunnel or box is down; parent/main-chat attempts hit the same wall.

## Still needed (main chat or Haythem, read-only, no launch, no key events)
On the OptiPlex:
```
adb connect 10.0.0.156:5555
adb shell dumpsys activity exit-info com.mizan.sreebradio
adb logcat -b crash -d | grep -A 40 -i sreebradio
adb logcat -d -t '2026-12-19 01:55:00.000' | grep -iE 'AndroidRuntime|sreebradio|FATAL'
```
Save the exact exception + top frames here, then hand to Codex / the v2 rewrite.
Note: logcat buffers rotate — pull soon; exit-info survives longer.

## Codex (Astra) audit status
Not run — Codex lives on the OptiPlex, unreachable from this session. Prepared locally, ready to send:
- `codex-v2-snapshot/` + `codex-v2-snapshot.tgz` (476K): source-only v1.5 snapshot, no keystore/APK/build/.gradle, signing passwords/paths scrubbed to REDACTED in app/build.gradle.kts, secret scan clean (only false positives: variable named `token`, a test URL `token=<redacted>`).
- `codex-brief-v2.txt`: crash root-cause ranking + whole-app audit + clean-architecture redesign brief with design locks and full feature-parity list. Also copied inside the snapshot.
Send recipe once SSH works (check box disk first, delete nothing of Haythem's):
```
scp <same ssh flags> codex-v2-snapshot.tgz hay1@100.98.134.1:~/
ssh ... 'mkdir -p ~/sreeb-radio-codex-v2 && tar -xzf ~/codex-v2-snapshot.tgz -C ~/sreeb-radio-codex-v2 --strip-components=1 && cd ~/sreeb-radio-codex-v2 && codex exec "$(cat codex-brief-v2.txt)"'
```
(adjust codex invocation to the prior pattern in ~/sreeb-radio-codex/codex-brief.txt on the box;
if Plus limit-blocked, record reset time, do not retry-loop.)

## Update 02:05 EST — crash timing
Haythem: app opens fine, crashes after starting a station, ~10s into
playback. Ranked audit + guards shipped in v2: see CODEX-REPORT-V2.md
(top candidate: FGS start deadline while stream buffers / notification
permission denied; then session/UI artwork OOM). Stack trace still
needed from logcat to confirm — pull commands above.

## CONFIRMED 2026-12-19 02:19 EST — TV logcat pull
OptiPlex had been sleeping (Haythem confirmed); SSH worked after wake.
Exception: `ForegroundServiceDidNotStartInTimeException` for PlaybackService.
Stack: `Controller.startBackgroundService(MainActivity.kt:331)` ← `play` ←
`maybeAutoplay` ← `finishBoot`. 8 crashes 01:58–02:06 EST. Root cause:
v1.5 called startForegroundService() and relied on MediaSessionService
posting its notification after playback reached PLAYING; buffering /
notification-permission state meant startForeground() missed Android's
deadline, killing the app seconds into playback (incl. autoplay at boot).
v2.0 rewrite guard: PlaybackService calls startForeground() immediately in
onCreate with its own notification before session build, all guarded;
ServiceStartPolicy only starts FGS while activity foreground.
