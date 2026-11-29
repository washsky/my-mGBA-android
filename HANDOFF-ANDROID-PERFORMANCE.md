# Android mGBA performance handoff

## Workspace

- Repository: `/home/debian/ai/chat-on-steroids/android-work/mgba`
- Android project: `src/platform/android/`
- Device used for measurements: ADB target `192.168.2.45:5555`
- Package: `com.gitsnup.mgbaandroid`
- Build version: mGBA `0.10.5`, Android target SDK 34, min SDK 21

Read this file before editing. Continue in this existing worktree; do not reclone, clean, reset, or discard untracked files.

## Objective and diagnosis

The Android port was running GBA at roughly 17–18 FPS despite low emulation CPU use. Temporary instrumentation in `src/core/sync.c` measured approximately 56 ms per frame, with only 2.1–2.4 ms of emulation-thread CPU work, 1.2–1.6 ms of video wait, and 52.0–52.8 ms of audio wait (about 21 condition waits per frame). The bottleneck is audio synchronization/backpressure, not the CPU renderer or game core.

Disabling `audioSync` raised throughput to about 118–121 FPS but let the source audio queue fill to capacity. That is not an acceptable fix because it risks audio overflow and loses synchronized playback.

## Experiment results

All measurements below were taken on the Android device with audio and video sync enabled, except the explicitly marked audio-sync-off diagnostic:

| `audioBuffers` | Audio sync | Observed GBA rate |
|---:|---|---:|
| 1,024 | On | 17–18 FPS |
| 2,048 | On | 34–36 FPS |
| 4,096 | On | 58–65 FPS |
| 1,024 | Off | 118–121 FPS; rejected because the source queue filled |

With 4,096 frames and both sync options on, a GBC test ROM also ran at approximately 58–64 FPS. Test ROMs were the existing `FireRed-performance-test.gba` on the device and `cinema/gb/acid/cgb-acid2/test.gbc` (pushed to `/sdcard/Download/mgba-cgb-acid2.gbc`).

## Source changes currently intended to keep

1. `src/platform/android/android-main.c`: Android default `.audioBuffers` changed from `1024` to `4096`, with a comment explaining the Android audio-sync feedback loop.
2. `src/platform/android/app/src/main/java/org/libsdl/app/MGBAMenu.java`: Chinese menu fallback for `audioBuffers` changed from `1024` to `4096`. The menu's selectable values already include 4096 and 8192.

`audioSync = true`, `videoSync = true`, and `sampleRate = 44100` remain enabled/defaulted. The temporary diagnostic edits to `src/core/sync.c`, `src/platform/sdl/sdl-audio.c`, and `src/platform/sdl/sw-sdl2.c` were reverted; do not reintroduce them unless new instrumentation is needed.

Important configuration caveat: changing the default does not necessarily migrate existing user config files that explicitly contain `audioBuffers=1024`. Decide whether to preserve user choice or add a narrowly scoped migration. Do not blindly overwrite all user settings.

## Build and APK artifact

The Gradle `assembleRelease` build completed successfully. Build invocation (run from `src/platform/android`):

```bash
export JAVA_HOME=/home/debian/ai/chat-on-steroids/android-work/mgba-build/jdk-17.0.21+9
export ANDROID_HOME=/home/debian/ai/chat-on-steroids/android-work/mgba-build/sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
/home/debian/ai/chat-on-steroids/android-work/mgba-build/gradle-8.7/bin/gradle \
  --no-daemon \
  -PSDL2_SRC=/home/debian/ai/chat-on-steroids/android-work/mgba-build/SDL2 \
  -PMGBA_VERSION=0.10.5 assembleRelease
```

- Unsigned Gradle output: `src/platform/android/app/build/outputs/apk/release/app-release-unsigned.apk`
- Signed, aligned test APK: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/mgba-android-zh-perf-4096.apk`
- APK size: approximately 1.3 MB
- Package/version verified by `aapt`: `com.gitsnup.mgbaandroid`, `0.10.5`
- `zipalign -c -v 4` passed.
- `apksigner verify` passed for v1, v2, and v3 schemes. It is signed with the local Android **debug** keystore, not a production release key.
- SHA-256: `9ebaf13ffd9591edb5538656378a93ea13e2fd3c58b381c139b43b778a547879`

## Original handoff device state and validation gap (superseded below)

- Device config was left with `audioSync=1`, `audioBuffers=4096`, `videoSync=1`.
- A backup of the config from before the audio-sync experiment exists at the app-private path `files/mgba/config.ini.before-audiosync-test`.
- The last app installed during diagnosis was an instrumented diagnostic build (`mgba-android-zh-syncdiag3.apk`), not the final signed Release APK above.
- The final signed Release APK has been built and statically verified, but it has **not yet been installed and re-tested** after the instrumentation was removed.
- At the time of handoff the device's foreground app was not mGBA.

Next validation should install the final APK, launch it, verify the Chinese launcher/menu, load both test ROMs, confirm approximately 60 FPS with audio/video sync still enabled, listen for underruns/glitches, and check touch/controller input. Also inspect actual audio/video latency: the larger queue may trade latency for stable pacing.

Example install:

```bash
adb -s 192.168.2.45:5555 install -r \
  /home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/mgba-android-zh-perf-4096.apk
```

## Git/worktree cautions

`git status` currently reports tracked modifications in `CMakeLists.txt` and `src/platform/sdl/main.h`, plus the Android port under `src/platform/android/` as untracked files. This is the existing working Android port, not disposable build output. In particular, preserve the pthread configuration/ABI work in `src/platform/android/app/src/main/cpp/CMakeLists.txt` (`USE_PTHREADS` and `-pthread`). Do not run `git clean`, `git reset --hard`, or broad checkout commands.

The two intended audio-buffer changes are inside currently untracked Android files, so ordinary `git diff` will not display them. Inspect those files directly.

## Other prior audit work available

Two sleeping/reusable Chat On Steroids workers have already completed read-only Android audits:

- **Settings inventory**: categorized desktop `SettingsView` keys, Android menu coverage/gaps, and desktop menu actions missing or partial on Android.
- **Android UI architecture**: event loop and pause/render flow, recommended Android menu integration points, core-thread-safe settings application, SAF ROM/BIOS picker architecture, and scoped-storage implications.

They made no edits. Reuse those workers if follow-up questions concern the broader Android UI/settings/file-picker work.

## Suggested next actions

1. Install and validate the signed Release APK on the same device; do not rely only on the instrumented-build FPS numbers.
2. Compare audio quality and latency at 4,096 frames. If necessary, test 8,192 or an adaptive threshold, but keep audio sync enabled and verify no queue overflow/underrun.
3. Decide how to handle existing config files pinned to 1,024 without silently discarding user preferences.
4. Review the complete existing worktree and Android build scripts before making broader changes; keep the handoff file updated with test evidence.

## 2026-11-15: Stage-one Release validation

### Scope and final device state

- Read the handoff and checked `git status --short --untracked-files=all` before acting. The two tracked modifications and all untracked Android files were retained. No source code or settings were changed during this validation; only this handoff was edited. `USE_PTHREADS` and `-pthread` remain intact.
- Target: `192.168.2.45:5555`, Xiaomi/Redmi `23013RK75C` (mondrian), Android 15 / API 35. Thermal status was 0 at the observed checks.
- Installed the specified Release with `adb install -r`, then temporarily reinstalled the existing `mgba-android-zh-syncdiag3.apk` for comparison, and finally restored the specified Release. Do not assume the diagnostic build remains installed.
- Pulled the final installed `base.apk` back from the device: SHA-256 is still `9ebaf13ffd9591edb5538656378a93ea13e2fd3c58b381c139b43b778a547879`, exactly matching the requested Release artifact. Package/version remain `com.gitsnup.mgbaandroid` / `0.10.5`.
- The APK initially installed on the device was confirmed byte-identical to `mgba-android-zh-syncdiag3.apk` (SHA-256 `de43e064b50c3386539a4f45176479912f55c2c0c1f2ffa4ded932024cabc59b`).
- Release is not debuggable, so `run-as` fails on it as expected. Config/app-data backups were taken while the initial diagnostic build was still installed. No uninstall, clear-data, config replacement, reset, or clean was used.

### Performance comparison

Both versions used the same existing ROM files, `audioBuffers=4096`, `audioSync=1`, `videoSync=1`, 44100 Hz, no fast-forward, and the existing rendering settings (integer scaling/aspect on, frame skipping 0). After warm-up, captured approximately 65 seconds per ROM/version without screen/audio recording or menu interaction during the measurement window. GBA exercised the unattended FireRed intro/title sequence; GBC used cgb-acid2. This is a short sequential smoke comparison, not a long gameplay/thermal soak or a statistically repeated benchmark.

| ROM | Build | Timing batches | First-to-last batch interval | Throughput FPS | Sampled OSD FPS range |
|---|---|---:|---:|---:|---:|
| FireRed-performance-test.gba | Final Release | 131 | 65.090 s | 59.917 | 53.5–65.1 |
| FireRed-performance-test.gba | syncdiag3 | 130 | 64.515 s | 59.986 | 56.6–65.5 |
| mgba-cgb-acid2.gbc | Final Release | 130 | 64.394 s | 60.099 | 58.4–64.9 |
| mgba-cgb-acid2.gbc | syncdiag3 | 130 | 64.555 s | 59.949 | 56.5–64.9 |

Throughput is `(batch_count - 1) * 30 / (last_timestamp - first_timestamp)`, using the existing Android renderer's log emitted every 30 displayed frames. OSD samples are short rolling estimates and sometimes repeat across log entries; their min/max are not frame-time percentiles. Differences in measured throughput were about -0.12% for GBA and +0.25% for GBC (Release versus syncdiag3), with no material regression in this smoke test. Do not interpret the 65 FPS short-window peaks as sustained emulation speed.

The removed `mGBA Sync` core diagnostics were absent in the Release captures. Existing `mGBA frame timing avg` logging in `android-main.c` lines around 843–848 still exists and was used here; do not claim that every timing log in the project has been removed.

### Functional checks and remaining acceptance gaps

- Chinese launcher, native ROM picker/import, game menu, settings categories, and scrollable audio/video settings were exercised successfully. Actual menu values showed 4096 samples, 44100 Hz, video sync enabled, audio sync enabled. Back navigation and resume worked.
- GBA intro/title/in-game instruction screens rendered. GBC cgb-acid2 displayed the expected yellow face and `HELLO WORLD!` scene. This was visual inspection, not a pixel-by-pixel automated image test.
- ADB-injected touchscreen input on the actual device verified Start advancing into the FireRed instruction screens, A advancing the instruction page, and B returning to the previous page. The Android gear/menu button and scrolling also worked. Multi-touch combinations, every directional/shoulder/Select binding, and physical finger feel have not been exhaustively tested.
- Audio output was active through AAudio: stereo PCM at 44100 Hz, mixed to the device's 48000 Hz output. App-specific AudioFlinger track underruns remained 0 before/after both Release sampling windows (GBA track 178, GBC track 184). Global mixer counters include other activity and must not be mistaken for app-specific counters.
- Separately recorded about 20 seconds of GBA internal playback with `scrcpy --no-video --no-playback --no-control --audio-source=playback`. FFmpeg decoded it successfully; the recording contains nonzero audio (RMS approximately -20 dBFS, peak approximately -4.88 dBFS). Capture was outside the performance sampling window. This does **not** establish absence of clicks, source-side zero-filling, dropped samples, or audible delay. cgb-acid2 is a graphics test and does not validate GBC music playback.
- No physical GAMEPAD/JOYSTICK source was enumerated by `dumpsys input`; the available DPAD/keyboard source is not proof of a physical gamepad. Real controller buttons/axes, hot-plug/reconnect, and speaker/headphone listening still need an on-site operator. A tool-based attempt to hand that step to the user did not record a request because the connector lacked exact chat identity. Do not assume the user has already completed it.
- **Acceptance status: remote performance/basic UI/basic touch checks passed; full stage-one acceptance remains open for physical controller and subjective audio checks. No adaptive-sync implementation has started.**

### Configuration preservation and latency findings

- `config-before.ini`, `config-after-release.ini`, and `config-after-diagnostic.ini` are byte-identical. Active config explicitly uses 4096 with both sync options on. The pre-existing `files/mgba/config.ini.before-audiosync-test` backup explicitly contains `audioBuffers=1024` and both sync options enabled; it was inspected, not restored.
- A default of 4096 cannot override an existing explicit 1024 setting. Preserve explicit values. If migration is proposed, first distinguish an unset option from a saved value; historical explicit 1024 alone cannot reliably reveal whether it was a deliberate user choice. Prefer an explained opt-in recommendation or an explicit automatic-buffer setting with separate versioned metadata rather than silently rewriting settings.
- At 44100 Hz, one block of 1024/2048/4096/8192 stereo sample **frames** represents approximately 23.2/46.4/92.9/185.8 ms. The change from 1024 to 4096 adds 69.7 ms of block duration; this is not a measured increase in end-to-end input-to-sound latency.
- AudioFlinger reported approximately 130.48 → 148.45 ms for the GBA track and 128.65 → 129.40 ms for GBC at the sampled snapshots. These framework estimates are not an end-to-end latency measurement and should not simply be added to every queue/block duration, which can overlap.

### Next technical work, after the outstanding acceptance checks

1. Measure input-to-visible-response and input-to-sound with a repeatable stimulus and timestamps/recording. Separate emulator source-queue occupancy, resampler staging, SDL callback block size, and device queue latency. Include a ROM with continuous GBC audio, actual gameplay, and a longer soak test.
2. Audit the currently used SDL2 AAudio path before designing an adaptive controller. In `mgba-build/SDL2/src/audio/aaudio/SDL_aaudio.c`, `aaudio_PlayDevice` uses `1 * 1000 * 1000` ns despite an `8 ms` comment, and a positive short `AAudioStream_write` return is only debug-logged, without an explicit retry of the remaining frames in that function. SDL2's git worktree was clean when checked. This is a source-review lead, **not** a proven runtime partial-write/audio-loss diagnosis. Measure requested/written frames and underruns with low-overhead counters in a separate diagnostic build before changing it.
3. Evaluate decoupling callback/output block size from the producer high-water threshold in `src/platform/sdl/sdl-audio.c`. Any adaptive low/high watermark scheme should keep both synchronization options enabled, use bounded occupancy targets plus hysteresis, increase headroom quickly on confirmed underruns, and reduce it slowly after stable operation. A persistent queue-full condition, dropped/zero-filled audio, speed drift, or worse latency must fail the experiment even if the FPS looks good.
4. Keep the known-good 4096 Release available as the rollback/control. Make one narrow change at a time, rebuild, then repeat GBA/GBC performance, audio quality, latency, focus/pause/resume, and controller checks. Preserve pthread ABI defines and existing Chinese/Android UI.

### Build and reproducible evidence

- Re-ran the handoff's Gradle `assembleRelease` invocation with the same JDK, SDK, SDL2 path, and version: `BUILD SUCCESSFUL in 10s`, 48 actionable tasks (3 executed, 45 up-to-date). Native CMake configuration/build tasks ran; this was an incremental build, not a clean rebuild. The tested/installed signed APK was kept unchanged.
- Evidence directory: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/stage1-release-20261115/`.
- Backups: `app-data-before.tar` (app files/shared preferences), `installed-before.apk`, the three config snapshots above, `package-before.txt`, and `worktree-before.json` (3216 file hashes).
- Measurements: `gba-release-60s.log`, `gbc-release-60s.log`, `gba-syncdiag3-60s.log`, `gbc-syncdiag3-60s.log`, `performance-summary.json`, and paired `gba/gbc-audio-before/after.txt` dumps. The `60s` filenames contain roughly 65-second captures, as quantified in the table.
- Screenshots include `launcher-ready.png`, `release-sync-settings-bottom.png`, `gba-title-before-touch.png`, `gbc-release.png`, `final-release-start-long.png`, `touch-A.png`, and `touch-B.png`. `gba-release-audio.mka` contains the internal-audio recording. `rebuild-release.log` contains the build result; `installed-final.apk` verifies the final installed Release bytes.

## 2026-11-16: Small output buffers, independent sync headroom, and link audit

### User direction and scope

- The user explicitly deferred physical-controller testing and authorized continuing the next technical work. Subjective listening and end-to-end latency remain unverified; do not report them as passed.
- The user also asked whether missing exchange/multiplayer functionality can be implemented. The link work in this turn was a source/architecture audit, not an implemented trading or network feature.
- Kept all prior modifications and untracked Android/UI files. The existing tracked `CMakeLists.txt` / `src/platform/sdl/main.h` diff was compared before/after and remained identical. Pthread ABI flags were retained.

### Measured audio finding

Temporary counters in the mGBA SDL callback and SDL2 AAudio write path logged aggregates about once every two seconds. They counted requested/supplied output frames, callback shortfalls/zero-fill, AAudio requested/written frames, errors, and xrun counts. They did not change synchronization in the baseline probe. Separate signed Release diagnostic APKs were built and installed on the same Android device; no recording/menu activity occurred in the performance windows.

| GBA probe | Output callback frames | Sync headroom in output-frame units | Throughput | Requested output frames | Supplied frames | Zero-filled fraction |
|---|---:|---:|---:|---:|---:|---:|
| Existing behavior, 4096 config | 4096 | 4096 | 60.021 FPS | 1,798,144 | 1,798,144 | 0% |
| Existing behavior, 1024 config | 1024 | 1024 | 17.887 FPS | 1,875,968 | 557,832 | 70.2643% |
| Experimental independent watermark | 1024 | 4096 | 60.000 FPS | 1,768,448 | 1,768,448 | 0% |

GBC cgb-acid2 with 1024 callbacks / 4096 sync headroom likewise ran at 60.000 FPS, supplying all 1,765,376 requested frames. All four probe captures had zero measured AAudio short writes, errors, and xruns. Thus, short writes were not observed as the cause on this device. The 1024 baseline instead demonstrated source/resampler supply shortfalls while the device continued to accept a complete stream of audio padded with zeros. This explains why AudioFlinger/xrun counters alone missed the problem. Counters and frame windows have independent boundaries, so do not compare their totals as if they were one common interval; see `summary.json` for durations.

The experiment demonstrates that a callback-sized sync watermark causes the bad feedback behavior here, and that separating it restores supply and speed. It does not fully characterize every scheduling interaction inside that feedback loop, nor prove a universal minimum watermark for every Android device.

### Production change retained

- `src/platform/sdl/sdl-audio.c`: use a local `syncSamples` value for producer high-water calculation. On **Android SDL2 only**, floor this value at 4096, then apply the existing resampler margins, source/output-rate conversion, and source-capacity clamp.
- Keep the configured output callback size unchanged. A saved `audioBuffers=1024` remains 1024 on disk and produces 1024-frame callbacks. The observed converted source high-water was 6234 frames for GBA and 12469 for GBC; 4096 is the output-rate-domain headroom floor, not the raw source-frame threshold.
- Keep the Android default/menu fallback at 4096, both synchronization settings enabled, and the user's other configuration unchanged. No silent config migration was added. The fixed watermark separation is implemented; adaptive watermark tuning is still future work.
- Removed all temporary callback/AAudio probe counters before building the final APK. External SDL2 source was restored byte-for-byte to its pre-test backup, and its git worktree is clean. The final APK's `libSDL2.so` is byte-identical to the previous known-good Release; neither native library contains `mGBA AudioProbe:` or `mGBA AAudioProbe:` strings. Existing Android frame-timing logs remain as previously documented.

### Final APK validation and configuration

- Final non-instrumented signed Release: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/stage2-audio-20261116/mgba-android-zh-audio-watermark.apk`.
- SHA-256: `41f36a253d419c7d13170c141c69c3b979f894972663cedf04d2318ed60d50e9`. Package/version remain `com.gitsnup.mgbaandroid` / `0.10.5`. Signed with the same local debug keystore; not a production store key.
- `assembleRelease` passed (`BUILD SUCCESSFUL in 13s`); alignment and v1/v2/v3 signature verification passed. The original `mgba-android-zh-perf-4096.apk` was left untouched as a rollback/control.
- Final non-instrumented APK, 1024 output config: GBA 131 timing batches over 64.963 s = **60.034 FPS**; GBC 130 batches over 64.486 s = **60.013 FPS**. GBA background/home → foreground resume also returned to approximately 60 FPS in a separate 15-second sample. These are short intro/title/graphics-test runs, not a long gameplay soak or a completed real-game audio-quality acceptance.
- After restoring the original 4096 config, the same final APK's GBA control run measured 80 batches over 39.625 s = **59.811 FPS**. A separate roughly 20-second internal audio capture decoded successfully and contained nonzero audio (overall RMS about -19.59 dBFS, peak about -4.08 dBFS); recording was outside that timing window. Final GBC and GBA screenshots were visually inspected.
- Pulled the final installed `base.apk` to this turn's `installed-final.apk` and confirmed SHA-256 matches the new Release above. Rechecked the original rollback APK's unchanged SHA-256. The source-file hash audit against the previous handoff found only this document and `src/platform/sdl/sdl-audio.c` changed, with no missing source files; see `worktree-final-check.json`.
- One earlier GBA final-APK capture overlapped the start of the home/resume test. It was retained as `gba-interrupted-1024.log` and excluded from benchmark results; the uncontaminated GBA run above replaced it.
- Backed up the current app files/preferences before testing. The temporary config differed from the pre-test config only in `audioBuffers=4096` → `1024`. After testing, changed that key back and verified `config-restored.ini` byte-identical to the current-turn `config-before.ini`; no whole-config replacement was needed. The new Release is installed with the user's original 4096 config restored, not left at the temporary 1024 setting.
- Framework audio latency snapshots with 1024 blocks still varied roughly 129–192 ms, with a 5316-frame AudioTrack capacity. Smaller callbacks and zero supply shortfalls do **not** establish lower end-to-end latency. Further work should measure/tune the device queue and actual producer occupancy, rather than claiming the 69.7 ms difference in nominal block durations as a measured latency win.

### Exchange / multiplayer capability audit

| Scenario | Current Android port | Existing basis / next work |
|---|---|---|
| Single-device GB/GBC cable link | Not connected in frontend | Core `GBSIOLockstep` / two-player nodes exist |
| Single-device GBA cable link (including compatible Pokemon trade/battle flows) | Not connected in frontend | Core `GBASIOLockstepCoordinator`, driver, and thread-user APIs exist; Qt `MultiplayerController` is an integration reference |
| Two phones over Wi-Fi/LAN/Internet | Not implemented | Needs a network/session/synchronization design and testing; local core lockstep is not automatically network transport |
| Original GBA Wireless Adapter / wireless Union Room protocol | Not supported by this core/frontend | Separate peripheral/protocol work; ordinary cable-link trading does not require this adapter |

Evidence: `README.md` lists local same-computer cable link as supported and networked cable link / wireless adapter as planned. `src/platform/qt/MultiplayerController.cpp` attaches GBA/GB link drivers and manages per-player saves. Android `android-main.c` has a single active thread/renderer/audio context, no lockstep attachment/session manager, and `MGBAMenu.java` exposes no link session actions. The manifest has one `singleInstance` SDL activity and no INTERNET permission. Launching another copy of the same activity will not create an independently linked emulator session.

Upstream references checked: https://github.com/mgba-emu/mgba and https://mgba.io/faq.html (local cable support; wireless adapter not supported). Do not infer that the Android port inherited Qt's multiplayer UI simply because the core contains the implementation.

The first practical implementation target is **two local sessions on one phone**, with independent ROM/save selection, a two-screen or session-switching UI, and both cores continuing to run when input focus changes. Attach the existing link coordinator/drivers with correct thread lifetimes; route input/commands by session; drain or coordinate both audio paths so a hidden/muted peer cannot stall the link. Give each session a separate save target and back up chosen saves before connecting. Coordinate pause/resume, teardown, disconnect, and incompatible-platform failures; constrain unsynchronized rewind/fast-forward during a link session. Validate with a cable test/homebrew ROM first, then actual compatible game versions and an in-game trade followed by save/reload verification. No real trade has been performed yet. Networked play is a later scope, not an extra menu toggle on top of the current single-session app.

### Evidence and follow-up

- Evidence directory: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/stage2-audio-20261116/`.
- `app-data-before.tar`, `config-before.ini`, `config-test-1024.ini`, `config-after-tests-1024.ini`, `config-restored.ini`, and the original-source backups preserve the setup.
- Probe APKs/logs, `watermark-and-callback-probe.patch`, `aaudio-probe.patch`, `final-source.patch`, build logs, final AudioFlinger snapshots, `native-artifact-check.json`, and `summary.json` capture the experiments and cleanup. `launch_rom.py` and `analyze_logs.py` reproduce ROM selection and log aggregation. A bounded `timeout` around logcat normally exits 124 after collecting the requested duration; this is not an app failure.
- Next: retain this fixed-headroom control; measure real audio latency and continuous GBC audio/gameplay across more devices and smaller block sizes before adding adaptive tuning or lowering defaults. In parallel project planning, make local dual-session link play a separate feature with save/lifecycle/input isolation, rather than claiming exchange support before a real handshake/trade test passes. Physical-controller work remains deferred per the user.

## 2026-11-16: External saves and experimental two-device Wi-Fi link

This section supersedes the earlier **not implemented** multiplayer inventory. External save import and an experimental GBA LAN frontend now exist, and a real in-game Pokemon cable trade was exercised on two physical devices. The earlier audio watermark change, pthread ABI flags, Chinese UI, and existing worktree were preserved.

### Devices, ADB, and original files

- Use the current user's environment `adb`, resolved to `/usr/local/bin/adb`. Do **not** prepend SDK platform-tools to PATH for device operations. Only targets `192.168.2.45:5555` and `192.168.2.32:5555` were used; other attached devices were left alone.
- Phone 45 is the previous mondrian / API 35 device; phone 32 is Xiaomi `21051182G`, API 33, 2560x1600 in landscape. Phone 32 initially had no `com.gitsnup.mgbaandroid` package.
- Original user ROM: `/storage/emulated/0/Android/data/com.byfen.market/files/roms/gba/93034/kdygyl.gba`.
- Original state: `/storage/emulated/0/Android/data/com.byfen.market/files/states/13357783/gba/93034/kdygyl.state2`.
- The state is gzip, 50,941 bytes compressed / 528,448 bytes decompressed. It has mGBA GBA state version 9 and matching `POKEMON LEAF/BPGE` header; this core can load it. Its extdata contains a 131,072-byte battery save and RTC data. This does not imply arbitrary other-emulator state compatibility.
- Test copies were pulled and placed in this app's own `files/Imports` directory. The original Byfen files were never written. Final original-device hashes match the pulled baseline: ROM `b615ad1796d58958e1d247e7b609068553df89acbe5bec70e2854f299dbeb003`; state `f12acf40da49ebb984df0621740332e54469f540782fc227d531c49b5c782d28`.
- Before changes/testing, phone 45 app files/preferences were backed up to `app-data-device45-before.tar` while temporarily using the existing debuggable diagnostic APK. The final installed APK is Release, not debuggable.

### External save implementation and UI

- New `src/platform/android/android-save.c/.h`: import a raw battery save or mGBA instant state on the core thread; create an exclusive raw instant-state backup including SRAM/RTC before changing progress; restore that backup if loading fails. Backup creation uses `O_RDWR|O_CREAT|O_EXCL` because state serialization needs readable mapping.
- Supported raw battery sizes are 512, 2048, 8192, 16384, 32768, 65536, and 131072 bytes. Import resets the core after restoring battery data. An arbitrary raw save has no reliable ROM identity, so the user must select the correct game. Instant-state title/version/ROM checks remain upstream's checks; CRC differences may be warnings rather than hard rejection.
- Java SAF import handles gzip for instant states only, with bounded decompression (16 MiB); imports into unique internal copies and never edits the source. ROM caching now hashes content before reusing a legacy filename, retaining existing same-ROM saves and avoiding truncating an active ROM or replacing a different same-name ROM.
- Tools menu entries: **加载外部即时存档…**, **导入游戏存档（.sav）…**, and local **应用导入目录** alternatives. **恢复自动备份…** browses internal `mgba-backups`; **读取联机恢复副本…** browses internal `mgba-network`.
- Launcher also has **从应用导入目录选择 ROM…**. Its external directory is `/sdcard/Android/data/com.gitsnup.mgbaandroid/files/Imports/`. A PC can copy files there with ADB. The system picker remains available. Stock Android scoped storage may prevent selecting another app's Android/data directory, so the supplied Byfen files were accessed through ADB and copied into this app's directory.
- Phone 32's DocumentsUI hung on a blank splash and its UIAutomator dump exited 137. Do not repeatedly open that picker there; use the built-in import-directory browser. Its ordinary native dialogs and SDL touch controls work. Phone 45 UIAutomator works; `ui.py` selects native labels there. Phone 32 verification used screenshots and ADB touch coordinates. No unrelated user automation/processes were killed.

### Network design — read before extending

- New `src/platform/android/android-net.c/.h`, linked through Android CMake with zlib; manifest adds INTERNET. Main-thread/JNI/render integration is in `android-main.c`; Chinese controls are in `MGBAMenu.java`.
- **Host runs both emulation cores.** The guest uploads a private ROM and current instant state with SRAM/RTC. Host attaches both GBA cores to `GBASIOLockstepCoordinator` with `mLockstepThreadUser` IDs 0/1. Actual GBA cable timing stays local to the host. This is not distributed cycle lockstep with one independently running emulator per phone.
- Guest's local core/audio stay paused during the session. Guest sends input edges and receives zlib-compressed player-two 240x160 frames every four emulated frames, approximately 15 FPS. Guest audio is not implemented. Host primary retains normal audio/video synchronization; secondary audio is drained to avoid backpressure. Both peers are informed of these limitations in Chinese UI.
- IPv4 TCP port 8765, six-digit room code, one host/one guest. Packet headers carry magic/version/type/size; ROM, state, and frame sizes are bounded. Partial I/O handles timeout/disconnect. This is a trusted-LAN prototype without encryption or Internet traversal/discovery, not original GBA Wireless Adapter support.
- Host writes guest ROM and states to unique app-private `mgba-network/session-<time>-<ticks>/` directories. Primary and guest progress are backed up before connecting. Fast-forward, rewind, ROM changes, and state loads are restricted during a session; the busy menu exposes return, status refresh, and disconnect.
- Guest input preserves press/release edges with a bounded queue and the host applies one edge per emulated frame. Menu/background handling releases guest key state. SDL texture stride is initialized in `sw-sdl2.c` and refreshed after Android texture locks before copying remote frames.
- Normal disconnect, initiated by either device, stops linked cores safely, writes host `peer-recovery.ss`, returns the latest player-two state to guest `state-in.ss`, restores guest SRAM/state, and resumes local emulation. Guest import also creates a rollback backup. Final status distinguishes send/write failures from successful recovery.
- First **leave the game's cable/trade room**, then use **断开并取回进度**. A live state inside a game's active link protocol can depend on the other player even after the frontend detaches the cable.
- A detected network interruption attempts a recovery file on the host, but abrupt host process death/power loss has no periodic-progress guarantee. Do not claim that force-killing the host preserves latest guest progress. No reconnect/resume protocol or periodic checkpoint is implemented.

### Real-device results

| Check | Observed result |
|---|---|
| Supplied gzip .state2 | Loaded on both devices; scene matches the reference outside the Pokemon Center. Rechecked on final APK on phone 45. |
| Raw .sav | 131072-byte battery save extracted from the supplied state imported successfully on phone 32. |
| Invalid state | Rejected with Chinese error; loading-before progress restored. A backup from this failed test was later successfully loaded via the backup browser. |
| Two-device session | Guest uploaded ROM/state; host logged `linked cores=2`; guest received a distinct player-two view. Guest movement did not move player one. |
| Actual game link | Both instances entered the cable club via the right-hand upstairs attendant, recognized 2P, entered the same trading room, and displayed both parties. |
| Actual trade | Player 1 traded level-8 猴怪 for player 2's level-11 妙蛙种子. Both receipt animations completed; player 1 then had two 妙蛙种子 plus 烈雀, player 2 two 猴怪 plus 烈雀. Test used two copies of the same original ROM/save, both trainer WOW. |
| Guest-initiated disconnect | After leaving the in-game room, guest received and loaded latest progress; host retained recovery copy. 604608 driver-completion callbacks were reported by the end of this session (counts both drivers, not network packets/trades). |
| Save persistence | After guest resumed locally, reset the emulator, selected Continue from the game's battery save, passed the recap, and verified two 猴怪 plus 烈雀 again. |
| Final APK regression | Wrong room code rejected; newly created room connected; guest Start/input and video worked; host menu pause/resume/disconnect did not deadlock and guest recovered state successfully. |
| Recovery browser | On final APK, phone 32 loaded the original trade session's returned `state-in.ss` and resumed in the upstairs Pokemon Center. |
| Final GBC smoke | cgb-acid2 rendered the expected face; GBC network start is explicitly rejected with Chinese explanation. |

The complete Pokemon trade was performed on `mgba-net-import.apk` immediately before final hardening. The final APK additionally fixes init-failure cleanup, status logging/recovery accuracy, guest menu key release, and join instructions. It was rebuilt, installed on both devices, and rechecked for connection/input/video, wrong-code rejection, host-initiated recovery, gzip-state import, backup/recovery browsing, and GBC rendering/platform rejection. A second full Pokemon trade was not repeated after those small fixes.

- Final host GBA network sample: 51 timing batches over 24.957 s = **60.103 FPS**. Final GBC single-player sample: 32 batches over 15.380 s = **60.468 FPS**. These are short smoke windows; do not treat them as a new rigorous comparison/thermal soak. Guest screenshots during the full trade generally showed approximately 13–16 FPS.
- Prior fixed-watermark audio production code is unchanged; `libSDL2.so` is byte-identical to the stage-two APK. Both sync options/default buffer policy are retained, and no config migration was introduced. New subjective audio quality/latency acceptance was not performed; guest intentionally has no audio. Physical controller work remains deferred.
- In-game save prompts operated only on this app's private imported game copies. Original Byfen ROM/state hashes remained unchanged.

### Final build, evidence, and next work

- Evidence root: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/stage3-import-net-20261116/`.
- Final signed/aligned APK: `mgba-android-zh-save-wifi.apk` in that directory; 1,254,387 bytes; SHA-256 `ed6219dc1b31bc5b87daf2c483b93081391917379b906280465035da8807fcf2`.
- Final `assembleRelease` passed in 12 s, 48 tasks. Zip alignment and v1/v2/v3 signature verification passed. Same local Android debug keystore; this is not a production store signing key. Both devices' pulled installed base.apk hashes exactly match the final APK (`installed-final-hashes.json`).
- Build uses the same Gradle/JDK/SDK/SDL2/version arguments documented earlier, with only JDK bin prepended to PATH. See `build-final.log`. Do not replace user-environment ADB with the SDK binary.
- `trade-net45.log`, `trade-net32.log`, `trade-list*`, `trade-animation*`, `trade-saved*`, `returned-party32.png`, and `reloaded-party32.png` establish handshake/trade/return/persistence. `final-regression*.log`, `final-net-performance45.log`, `final-gbc-performance45.log`, and `final-performance.json` cover final regression.
- Final-version gzip import screenshot: `final-import45.png`; recovery-browser screenshots: `recovery-folders32.png`, `recovery-files32.png`, `recovery-result32.png`, `final-restored-post-trade32.png`. The original trade guest state is phone 32 internal `mgba-network/session-1794812701-810560/state-in.ss`.
- Phone 45's post-trade rollback snapshot from the invalid-state test is internal `mgba-backups/before-import-1794813833-1851302-3.ss`. It preserves player 1's trade result before the later regression import of the original source state.
- Final device state: both devices run the final APK locally with no active network session. Phone 45 was restored from that post-trade backup; phone 32 from its original trade-session returned state. `final-party45.png` and `final-party32.png` visually confirm two 妙蛙种子 plus 烈雀 and two 猴怪 plus 烈雀, respectively, at approximately 60 FPS.
- Original source copies `*.before`, `tracked-before.patch`, `stage3-existing-android-changes.patch`, `final-tracked.patch`, and `source-preservation-check.json` document changes. Hash comparison against the stage-one 3216-file inventory found **no missing existing source files**. Pre-existing CMakeLists.txt/main.h changes and stage-two audio change were retained. Four new save/network C/header files are part of this work. Android still appears untracked as a whole; ordinary git diff does not include that directory. Do not clean/reset it.
- Next priorities: periodic crash-recovery checkpoints and reconnect UX; async error notification rather than status-menu-only failures; malformed/timeout upload tests; sustained gameplay/audio/latency and background/reconnect testing; independent ROM/save pairs and battle/other-game link coverage; guest audio and better video pacing/bandwidth. GB/GBC LAN is still unsupported. Do not describe this as universal/production-ready multiplayer or a wireless-adapter implementation.

## 2026-11-16 stage four — settings, direct state opening, and file management

This section supersedes the earlier menu/file-picker descriptions. The requested settings and file-management work is implemented in the existing worktree. No clean/reset, config migration, user-file overwrite, or removal of existing Android UI was performed. Physical controller testing remains deferred at the user's request. Stage-three multiplayer limitations above still apply.

### Implementation

- New Java helpers under `src/platform/android/app/src/main/java/org/libsdl/app/`: `MGBAUi.java`, `MGBASettingsPage.java`, `MGBASettings.java`, `MGBAFileTypes.java`, and `MGBABrowser.java`. Modified existing `MGBAMenu.java`, `SDLActivity.java`, `AndroidManifest.xml`, and `android-main.c`.
- Settings now use grouped scrollable pages, switches, explicit single-choice dialogs, and sliders with consistent dark Material styling. Toggling or choosing an option updates that row without rebuilding/resetting the page's scroll position. Canceling a choice preserves its current value. Merely opening settings does not write emulator options or coerce custom values. Existing audio/video, emulation, touch/input, interface, GB/GBA, BIOS, and path controls remain available; resetting input mappings requires confirmation.
- Unified Chinese file browser: recent files, this app's Imports, automatic backups, network recovery directories, persisted SAF folder authorizations, and system file picker. It supports current-directory search, ROM/instant-state/battery-save filtering, name/newest/size sorting, file sizes/types/dates, and long-press open/export/details. Removing a recent record or folder authorization does not delete the source file. Directory queries run off the UI thread, clear stale rows while loading, and cap at 4000 entries.
- Filename recognition accepts `.state`, `.state0`, `.state1`, `.state12`, `.STATE99`, literal `.stateX`, `.ss`, `.ss0` etc., with optional `.gz`. mGBA GBA/GB state magic is also detected regardless of filename, including gzip and short content-provider reads. ROM and battery-save suffixes still work. **No renaming is required, but a suffix does not make another emulator's incompatible binary format loadable. The matching ROM is still required.**
- Tapping an instant state prepares a bounded private copy, automatically backs up current progress, loads on the core thread, and resumes on success. With no game loaded, the UI asks for the corresponding ROM and loads the prepared state from a native `onGameReady()` callback. A failed/incompatible load restores the pre-load state and offers selecting the correct game. Battery-save replacement and switching ROMs require explicit confirmation.
- `ACTION_VIEW` supports external file-manager opens for content/file URIs, both cold start and warm single-instance delivery. Replaced the old content-URI `.getPath()`/drop-file route. Warm opens dismiss previous menus; busy imports/network sessions reject overlapping opens. Raw file URIs are limited to external-storage paths; scoped-storage permission requirements remain in effect.
- Final review reproduced a transition race: an ACTION_VIEW arriving after the old core stopped but before the new ROM became ready was queued for the launcher, which does not reopen during direct ROM switches. `onGameReady()` now drains `pendingOpen` before a prepared pending save. Final signed-APK regression switched GBC -> 32 MiB Emerald, sent `.state1` one second after confirming the ROM switch, and successfully loaded the dialogue state (`final-rapid-state1-45.png/.log`). The earlier missed-open boot screenshot is named `prequeue-fix-missed-state1-45.png`, not success evidence.
- Recent entries retain both original URI/name and the app-private imported path/request type. Reopening a cached ROM uses that exact path, preserving its associated save filenames even after the original URI permission expires or source is moved. Import sources are never edited. Export writes a user-selected document copy; exporting a cached gzip state produces the equivalent **raw decompressed mGBA state**, which remains loadable.
- Instant slots now show empty/occupied, confirm overwriting, report actual native failures, and resume after success. Loading an occupied slot first creates an automatic rollback snapshot. Native JNI additions cover ROM validation, pre-switch backup, slot occupancy/action errors, and game-ready notification; stage-three save/network modules are unchanged.
- There is no new broad storage permission. Authorized directories use persistent read-only SAF grants. Android may prohibit browsing another app's Android/data directory. The system chooser opens the last authorized folder, otherwise Download; grant a subfolder rather than Download root. Unreadable files now produce a Chinese permission explanation suggesting a readable Download copy selected through the system picker.

### Device tests and user-file preservation

- Evidence root: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/stage4-settings-files-20261116/`. All device commands used the user's `/usr/local/bin/adb`; targets remain 45 and 32 only.
- Both devices have the latest signed Release APK installed. Phone 45 received the full UI/import regression. Phone 32's initial probe exercised the new launcher/browser and opened its ROM; later final installs were verified without taking over its foreground apps. Its known DocumentsUI/UIAutomator problems remain; no new full two-device trade was repeated for this UI change.
- The original supplied LeafGreen gzip `.state2` loads under literal `.stateX` and numbered `.state12` names. Cold-open `.stateX` -> select ROM -> automatic state load passed (`cold-stateX-loaded45.png`). A SAF-authorized fixture subfolder `Download/mgba-ui-stage4-20261116` was browsed, `direct.state12` selected through a content URI, and loaded after selecting the cached ROM from Recent. The test-only external `ui-test-leaf.gba` source was deliberately removed first; the cached-ROM flow still worked (`cached-rom-tree-state45.png`).
- Long-press export of that Recent state through ACTION_CREATE_DOCUMENT produced `Download/mgba-ui-stage4-20261116/ui-export.state12`, exactly 528448 bytes and byte-identical to the original `.state2` after decompression (SHA-256 `41db0d1c0e6b852c42d78bb3ec0e23f2fe5ae618dfadb915bc40c5c53f55ddbd`). The gzip fixture remains unchanged. DocumentsUI's temporary newest-first sorting was restored to filename A-Z.
- The user has replaced the earlier app Imports files with `kdygqhdmy.gba` (33554188 bytes) and `kdygqhdmy.state1` (69374 bytes gzip, 528448 bytes decoded, mGBA GBA v9, `POKEMON EMER/BPEE`). These two existing files are **root-owned with mode 0770**, so the app gets EACCES despite their location in its external Imports directory. Their original bytes/ownership/permissions were left unchanged. `emerald-original-before.sha256` and `emerald-original-after.sha256` match. Use readable copies rather than changing originals.
- Created only test copies `Imports/ui-emerald.gba` and `ui-emerald.state1`, mode 0666. The copied `.state1` was rejected with rollback while LeafGreen was active (`state1-mismatch45.png`), then **选择对应游戏 -> ui-emerald.gba -> 备份并打开** automatically loaded the state successfully (`state1-emerald-loaded45.png`, dialogue scene). Rechecked cold `.state1` open -> Recent cached ROM on the signed final build. Root-owned original EACCES gives the new actionable Chinese explanation (`permission-error45.xml`).
- Final-build slot regression on the private test Emerald ROM: previously empty slot 9 saved and resumed; reopening showed occupied; overwrite confirmation canceled; loading slot 9 backed up and resumed successfully (`slot-overwrite45.png`). No existing user slot was overwritten.
- Settings regression: frame-counter switch toggled, value survived reopening, and original value was restored; row bounds/scroll position stayed stable. Audio-buffer choice Cancel retained 4096 and the viewport. Both audio and video synchronization remain enabled. Browser instant-state filter, newest-first sorting, and search narrowed the list to `ui-emerald.state1` (`final-browser-filter45.png`).
- Final Material-slider gesture test changed the existing touch-size value **120 -> 125**, reopened the page to verify persistence, then restored **120**; opacity stayed 48. Evidence: `touch-125-reopened45.xml`, `touch-120-restored45.xml`, and `final-touch45.png`. Existing touch settings were not reset to defaults.
- Short performance windows on phone 45: GBA Emerald **60.168 FPS** over 17.451 s (36 logged timing batches, before the last slider-only style change); GBC acid2 **59.923 FPS** over 15.520 s (32 batches, before the last Java intent-queue fix). Native/audio binaries were unaffected by those last Java changes. The expected acid2 face rendered correctly (`final-gbc45.png`). See `final-performance.json` and scoped logs. These are smoke windows, not a sustained thermal/subjective-audio comparison. No new human listening or end-to-end audio-latency measurement was performed.
- Standalone JVM filename/content/short-stream tests pass **25 checks**, including the actual supplied LeafGreen `.state2`, current Emerald `.state1`, and exported raw state (`format-test/result.txt`). Native compatibility was additionally exercised on-device, rather than inferred from extensions alone.
- Test-created external fixtures are `ui-demo.stateX`, `ui-emerald.gba/state1`, and the Download subfolder above; Recent also retains the private cached `ui-test-leaf.gba` whose external source was removed. Existing original `kdygqhdmy.*`, `invalid.state`, GBC ROM, app settings/saves, and all source files remain. Do not confuse these fixtures with user originals or delete arbitrary files when continuing.

### Build and follow-up

- Final artifact: `mgba-android-zh-files-settings.apk` in the evidence directory, **1278963 bytes**, SHA-256 **`48b068fdef8d636a8bfed502823b20f56c09287214a0746e48088caba9a91fdf`**. Signing remains the same local Android debug keystore used for the previous Release artifacts, not a production store key. Both pulled installed APK hashes match this exact hash (`installed-final-hashes.json`). Previous stage-three APK remains available for rollback.
- Build from `src/platform/android` with the same JDK17/SDK/Gradle8.7/SDL2/mGBA0.10.5 arguments above, prepending **only JDK bin** to PATH. Logs `build-ui-final*.log` cover successive compiled UI checks. Final `build-ui-final5.log`: **BUILD SUCCESSFUL in 13s**, 48 tasks (10 executed, 38 up-to-date). No SDK adb was substituted. Final zip alignment and APK v1/v2/v3 verification passed (`zipalign-final.txt`, `signature-final.txt`).
- Audio production source/defaults, pthread flags, and `android-save.c/.h` / `android-net.c/.h` are unchanged from stage three. `libSDL2.so` is byte-identical to the stage-three APK. Existing config choices, including explicit 1024, are preserved; no blanket rewrite/migration was added.
- `source-before.json` is the complete pre-stage-four source inventory; `preservation-check.json` records changed/new/missing files at completion. Android sources are still untracked as a whole; ordinary git diff omits most of this work. Preserve the entire directory.
- Inventory comparison: **3220 existing files retained, five new Java helpers, zero missing**. Only the handoff and four existing Android source/manifest files changed. Existing tracked CMake/SDL modifications and Android pthread build flags retain their baseline hashes. `git diff --check` passes.
- Final phone 45 state: no network session, private `ui-emerald.gba` loaded with the readable `.state1` test copy at the original dialogue. Phone 32's other foreground apps were left alone after background APK installation. All test imports created automatic rollback snapshots; original user-file hashes remain unchanged.
- Remaining validation: long-session subjective audio/latency, malformed external-provider lifecycle cases, large directory performance, and more Android versions/orientations. Physical controller work remains deferred. Network follow-up remains the stage-three list: guest audio/stream pacing, periodic recovery/reconnect, and broader games; this update does not turn the LAN prototype into universal distributed lockstep.

## 2026-11-17 stage five — speed, LAN discovery, frame pacing, and save exports

This section supersedes the earlier fast-forward restrictions, manual-only LAN discovery, and Android audio submission descriptions. All previous worktree files and pthread fixes are retained. The latest user clarified that FPS optimization means **actual frame-time stability, especially during fast-forward**, not a cosmetic FPS skin. HUD exponential smoothing was removed: it displays the measured half-second rate directly. Physical controller testing is still deferred.

Evidence directory: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/stage5-speed-discovery-20261117/`. Continue using `/usr/local/bin/adb` from the user's environment. Only phone 45 and 32 are authorized targets; other attached devices are unrelated. Phone 32 is in use by the user for another game: do not take its foreground or inject input without new authorization. On phone 45, the user explicitly chose “现在测试 45”, including temporary takeover, backup, testing, and restore.

### Native speed and real frame pacing

- `android-main.c`: speed policy is reapplied **after** `mCoreThreadRunFunction`, since its epilogue otherwise restores the old audio/video wait flags after the callback. Finite fast-forward keeps audio synchronization, disables renderer vsync, and temporarily suspends rewind recording. Returning to normal restores the configured synchronization and rewind behavior. F9 toggles persistent fast-forward; Tab remains hold-to-fast-forward. Target ratio/config is preserved, rather than overwritten on every toggle.
- Source-audio capacity grows transiently when needed for the chosen speed and returns to normal afterward. The fixed 16K source queue was insufficient at high multipliers: the first probe reached only about 156–172 emulated FPS at target 10x. With adequate capacity, probe2 measured approximately 580–636 emulated FPS. This is source queue capacity, separate from the persistent `audioBuffers` setting.
- A later real-frame-time investigation found severe bursts despite an average near 60 FPS. `pacing-baseline-controlled60s.log` includes 11.66 s normal plus 48.33 s 4x because the device was operated during sampling; do not label it a complete fixed-scene normal 60 s sample. Normal P99 was 141.78 ms; 4x averaged 21.95 rendered FPS with P99 145.74 ms. Drawing/present cost was much shorter than those gaps.
- CPU video pixels now live in owned memory. A complete frame is published under a short snapshot mutex in the core callback; SDL snapshots it, releases the core video lock, then uploads/presents. No core frame lock is held across GPU/vsync waiting. The completed-frame snapshot also prevents reading half-written core pixels when video synchronization is disabled for acceleration. A decoupling-only probe still showed P99 140.11 ms over 56.56 s, so it was not sufficient by itself.
- Finite, audio-synchronized emulation now uses monotonic deadlines per emulated frame. Excess time after a large stall is discarded instead of repaid as a burst. Unlimited fast-forward remains uncapped. A pacing-only probe with the old 4096 output callback improved 4x rendering to about 53.6 FPS but still had periodic ~80 ms stalls and normal speed around 53.9 FPS; this regression was not accepted as final.
- `src/platform/sdl/sdl-audio.c`: **retain the configured queue/resampler size and the existing Android minimum producer headroom of 4096**, but cap Android SDL2 **device callback/submission** size at 1024. This separates queue headroom from output cadence, preserves old config choices (including explicit 1024), and avoids waiting for one ~93 ms 4096-sample output block at 44.1 kHz. Non-Android and SDL3 paths are unchanged. Both audioSync and videoSync remain enabled in user configuration. Do not undo the earlier headroom fix when adjusting callback size.
- `debug.mgba.frame_timing=1` enables opt-in native per-present timing and batched stage logs, read at runloop start. `debug.mgba.frame_pacer=0` is a diagnostic startup override to disable the pacer; default is enabled. Set timing to 0 after measurement. These are device debug properties, not preference migrations. `measure-pacing.py` and `analyze-pacing.py` retain raw logs/statistics; rendered FPS and emulated frame counters are distinct.

### Touch and LAN

- Touch cells scale with short-side size and the user's percentage, instead of a fixed 90-physical-pixel ceiling. User range is 70–200%; even cell sizing prevents one-pixel D-pad overlap. D-pad/AB are near the screen edges; FF/RW sit above Start/Select without overlapping at larger sizes. Labels are centered and scaled; active FF shows target multiplier. Standalone extracted layout harness passed **11004 bounds/overlap checks** across seven screen shapes and every supported size (`layout-test-result.txt`). Existing user size/opacity choices are retained; during later tests the user selected size **110**, opacity **10**, ratio **4**.
- New `MGBALanDiscovery.java`: system Android NSD/DNS-SD service `_mgba-link._tcp.`, TXT protocol v2/game/code. A waiting host advertises; the guest browses a list and can connect by tapping, with manual IP/code fallback. Registration/discovery are cleaned up on lifecycle changes; stale callbacks, sequential resolution, lost rooms, and API21-compatible sorting are handled. No new broad storage or network permission was added.
- Actual phone32 discovery showed phone45's room (`mGBA -23013RK75C`, POKEMON LEAF, 192.168.2.45) after an initial delay; evidence `discovery-after-wait32.png`. No manual address/code was entered. The user switched phone32 to another game during the join attempt, so a complete new dual-device connection/trade was **not** verified at this stage. The previous stage-three successful trade is historical evidence, not a rerun.
- Network protocol version is now **2** (both phones must use matching builds). SPEED requests from either phone are host-authoritative and apply to both linked cores; finite LAN targets are 1x–10x. Waiting host retains acceleration. Disconnect restores normal speed and existing recovery semantics. Network streaming is wall-clock limited to 20 FPS to avoid multiplying traffic at 10x; guest still has about 15 FPS at normal speed and **no audio**. This is still host-two-core GBA cable emulation, not distributed core lockstep or GBA Wireless Adapter emulation. GB/GBC LAN remains unsupported.
- Busy-network menu now uses a custom status view plus visible speed/touch actions. Android AlertDialog `setMessage` plus `setItems` previously hid those actions. ROM/state replacement and save exporting remain blocked during an active session to avoid capturing inconsistent linked progress.

### Save usability and exports

- New **存档管理（导出／说明）** entry: export **current** instant progress, export game save, browse rollback backups, and a scrollable Chinese guide. Current export runs on the core thread into a unique private `mgba-exports/current-*.ss` or `.sav`, then uses ACTION_CREATE_DOCUMENT to write the selected external document. Canceling or completing the picker returns to the save manager. Fresh exports start in Download on API26+.
- Instant exports contain simulation state, savedata, RTC, and metadata; game-save exports clone current battery data without executing an in-game Save. No existing slot or original import is overwritten. Game Boy RTC-tailed battery data can be reimported when its size exactly matches the current core's savedata clone size, alongside existing supported raw sizes.
- File-manager long-press wording is now **导出此文件的副本**: copying an old imported state does not turn it into the current progress. Imported ROM/state originals remain unchanged; daily play uses managed working copies. Prefer reopening the same cached ROM through Recent. `.state2` is recognized directly but is not automatically bound to this app's slot 2. `.sav` versus instant state is a content distinction; internal versus external is a location distinction.
- New Chinese documentation: `src/platform/android/存档使用说明.md`. In-app guide also explains in-game Save versus emulator snapshot, exports for migration, and that clearing/uninstalling removes app-managed backups/Android-data files. A public exported backup is needed before uninstalling.
- Real-device fresh instant export produced `Download/mgba-ui-stage4-20261116/stage5-hud-current.ss`, 528514 bytes, and returned to the save manager. A readable copy was placed in this app's Imports and successfully loaded for pacing comparisons. Direct raw `file://` access to the Download copy was EACCES under scoped storage, as expected: use SAF/content grants or this app's Imports rather than assuming public path access. Further final export checks are recorded below when completed.

### Preservation and build checkpoint

- Stage-five baseline `source-before.json` inventories **3225** existing source files. Before test takeover, valid debuggable app-data archives were captured for both phones (`app-data45-before.tar`, `app-data32-before.tar`); these are evidence backups, not user-facing export UI.
- Phone45's most recent user-controlled LeafGreen progress before the frame-pacing takeover was captured by the normal pre-ROM-switch backup: `before-rom-1794867812-361752-2.ss`. Server copy `user-before-pacing.ss`, 528514 bytes, SHA-256 `0a55ae13c2e653425726b5ec15b6785e6a47867f610c1cf507a6d6f651caa7cb`; readable device restore copy `Imports/stage5-return-before-pacing.ss`. Restore this after the performance tests; it supersedes the earlier `user-before-hud.ss` checkpoint. Do not restore over later user play without taking a newer backup.
- Build helper: `bash <evidence>/build.sh <name> [--debug]`. It uses existing JDK17/SDK/Gradle8.7/SDL2 inputs, prepends only JDK bin to PATH, assembles Release, aligns, and signs with the same local Android debug keystore as prior releases. `--debug` uses an external Gradle init script solely for diagnostic APK run-as access; app/build.gradle is not modified. The final build must omit `--debug`, and signing/alignment/non-debuggable status must be verified.
- Current completion results/artifact/device state are appended below. Until that record is filled, do not treat a diagnostic APK as the final release.

### Completion record — verified Release and frame-time results

The final accepted design is the complete-frame CPU snapshot + early video-lock release + finite-speed monotonic pacing + smaller device audio submissions. Audio/video synchronization and the 4096 queue headroom fix are retained. No frame-rate display averaging is used to conceal fluctuations.

| Phone45 sample | Time represented | Rendered FPS | P99 present-to-present interval | Maximum interval | Frames >33.4 ms |
| --- | --- | --- | --- | --- | --- |
| Before pacing, normal portion of mixed baseline | 11.66 s | 59.42 | 141.78 ms | 149.38 ms | 124 |
| Before pacing, 4x portion of mixed baseline | 48.33 s | 21.95 | 145.74 ms | 155.42 ms | 520 |
| Accepted probe, normal | 59.95 s | 60.001 | 18.62 ms | 21.99 ms | 0 |
| Accepted probe, 4x | 59.99 s | 59.830 | 18.63 ms | 30.01 ms | 0 |
| Accepted probe, target 10x | 60.00 s | 60.120 | 18.85 ms | 22.26 ms | 0 |
| Final signed Release, GBA normal | 19.98 s | 59.999 | 18.47 ms | 19.59 ms | 0 |
| Final signed Release, GBC acid2 normal | 19.98 s | 60.001 | 18.69 ms | 20.56 ms | 0 |

- Actual emulated rates from counters over contiguous samples: before 4x **240.35 emulated FPS** despite only 21.95 rendered FPS; accepted 4x **239.25 emulated FPS**; accepted target10x **582.51 emulated FPS**, about **9.71x**, rather than a promise of exact 10x. HUD startup screenshot showed 9.8x/10x. Native presentation intervals measure submit cadence, not photon-to-eye display latency. The phone's physical display was at 120 Hz; other attached scrcpy virtual displays were not used for input. These are short windows in the LeafGreen test ROM plus GBC acid2, not sustained thermal results or a guarantee for every game/device.
- Quantitative source of truth: `frame-pacing-results.json` and corresponding raw logs. The accepted diagnostic build was `mgba-pacing-small-callback.apk`; the final native code differs only in disabling timing averages unless the opt-in property is on, removing a no-op timing line, and comments. The final Java change clarifies the audio queue hint. Final Release itself was installed and rechecked on phone45 for GBA/GBC, normal frame times, state restore, menu/guide, and both export types.
- Final artifact **`/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/mgba-android-zh-frame-pacing-saves.apk`**, also `mgba-final.apk` in the stage-five evidence directory: **1299443 bytes**, SHA-256 **`aca22d104b0209f61181779b82948fedcfb5557469edb3a1e658518a0c74c472`**. `build-final.log`: **BUILD SUCCESSFUL in 16s**, 48 tasks. Zip alignment and APK v1/v2/v3 signatures pass. The installed phone45 APK hash matches exactly; `DEBUGGABLE` is absent (`installed-final-verification.json`). Same local signing key as before; not a production store key.
- Phone32 remains on the protocol-v2 diagnostic `probe3` build from the earlier discovery test. It was **not** updated again while the user was playing another game. Its app data and foreground were left alone during this frame-pacing follow-up. Install the final Release there when safe, then rerun two-device speed authority/disconnect/recovery; do not claim those final-build tests already passed.
- Final Release save export: `.sav` written through SAF into `Download/mgba-stage5-20261117-0640.sav`, **131072 bytes**, SHA-256 `0df3062c74e94accb0763040653017c77a98624975ec69c3c9c7ce959302e54a`. It exactly matches tag2 savedata extracted from `user-before-pacing.ss` after restoring that checkpoint (`save-export-verification.json`). Save manager reappeared on success. The picker correctly started in Download.
- Final Release fresh instant export: `Download/stage5-leaf-20261117-064256.ss`, **528514 bytes**; server copy `final-current.ss`. A readable app-Imports copy `stage5-final-current.ss` was opened successfully on the same ROM (`final-state-roundtrip45.png`). Its savedata also matches the exported `.sav`. No old instant slot was overwritten. The Chinese save guide rendered as a scrollable page in the final build (`final-save-guide45.png`).
- Final phone45 state: same private `stage5-leaf.gba`, user's pre-pacing position outside the Pokemon Center restored, then fresh current-state export/reimport verified. Target ratio restored **10 -> 4**, normal speed active; touch size **110**, opacity **10**, audioBuffers **4096**, audio/video synchronization retained. Diagnostic property `debug.mgba.frame_timing` set to **0**; same-ROM backed-up reopen performed so the active runloop also stops per-frame/batched trace logging. Restore files and public exports are retained; user originals and existing slots were not deleted or overwritten.
- All **3225 preexisting source files retained; zero missing**. New sources are `MGBALanDiscovery.java`, `MGBAHud.java`, and the Chinese save guide. Tracked CMake, SDL main.h/sw-sdl2.c, Android CMake pthread flags, and app/build.gradle retain baseline hashes. SDL audio adds only the guarded Android SDL2 submission cap/comments on top of the existing producer-headroom fix. `git diff --check` passes; all Android untracked project files remain.
- Follow-up validation: sustained sessions with human audio listening and actual output latency, more demanding GBA games/phone models, and a fresh final-build dual-device LAN regression when phone32 is available. Guest audio and 15–20 FPS streaming, periodic recovery, and reconnect are still separate pending network work. Do not increase the LAN guest FPS claim based on these local phone45 rendering measurements.
- After the verified final restore/trace-disable screenshot `final-ready45.png` (60.1 FPS), the user resumed operating phone45 and opened/scrolled the save guide. An attempted extra final 4x smoke overlapped that interaction; those last two captures were renamed `user-resumed-not-speed-evidence-*` and are **not** speed evidence. No further device input was sent. Treat the user's newer live game position/UI as authoritative; do not restore the earlier test checkpoint over it. The target4 restoration was performed through the settings UI before the final save exports; there is no additional verified final-build 4x quantitative sample beyond the accepted probe's one-minute result above.

## 2026-11-17 stage six — unified game library, cheat manager, and 60 FPS LAN stream

Implementation and installation are complete; the final record below supersedes intermediate diagnostic-build/device status. User requested raising guest stream FPS, strengthening cheats, and one default directory containing per-game ROM/save/snapshots identified by ROM hash. Latest steering: **“都可以接管，我觉得还是让我本人测试吧，你写好编辑后安装后”** — both phones may be controlled for preservation/install, but leave further interactive gameplay testing to the user. Do not keep running lengthy interactive tests. Use the current user's `/usr/local/bin/adb` only.

Evidence: `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/stage6-library-cheats-stream-20261117/`. `source-before.json` captures all **3228** preexisting files. No clean/reset or source deletion. Existing stage-five SDL/audio/frame-pacing and pthread fixes are preserved.

### Implemented architecture

- `MGBAGameLibrary.java` (plain Java filesystem model): SHA-256 content identity; external app-specific `files/Games/<friendly-title>-<hash-prefix>/` managed game folder with `game.properties`. Same bytes under different names reuse the library ROM and its latest progress; different bytes remain separate. Copy into `.pending-UUID`, hash-check, then rename the completed directory. An invalid/modified existing library ROM is rejected, never overwritten. Source/cached files remain.
- Lazy legacy migration occurs on the next ROM open. Known old `files/mgba-imports` ROMs with the same digest are found. Explicit cached-ROM/current-game sources are preferred; otherwise multiple old copies require a UI choice. Old adjacent `.sav`, `.ss*`, `.state*`, `.cheats`, patches, etc. are copied; **all** old candidates' companions remain in `LegacyBackups` as well as the untouched original locations. Legacy ROM basename is retained so custom save/cheat directories continue matching old filenames. Custom path settings are not reset. For a live matching game, native current battery/instant exports are preserved before first migration; movement is in a `Backups/before-library.ss` copy, not silently turned into a battery save.
- New `MGBALibrary.java` adds the launcher/file-manager game catalog and per-game browse/details. Default battery saves and instant slots live beside the managed ROM. Native `android-save.c/.h` gains game-path/folder helpers: managed rollback states go into `Backups`, exports into `Exports`, network sessions into `Network`. Imported states/saves/cheats get per-game `Imports` copies; global legacy directories still exist. Root browser/save-manager routes point at current managed folders when available.
- New `android-cheats.c/.h`, JNI in `android-main.c`, and `MGBACheats.java`: grouped list/search, single toggle, add/edit with GBA/GB code format selection, delete, all-off, clear, import append/replace, export, and one-shot cheat button. New codes default disabled in the editor. Parsing/edits happen on an independent cheat-device copy. Invalid or incomplete lines leave live entries unchanged; commit preserves old cheat text plus a full current state, writes a same-directory exclusive temporary file, fsyncs/renames, then replaces live sets with ROM unpatch/detach handled. Manual changes persist explicitly while existing autoload/autosave preference values remain unchanged. Supports strict mGBA text and the upstream Libretro text format; arbitrary EZ Flash/private binary .cht formats are not claimed supported. `.cheats/.cht` are recognized in the unified browser.
- LAN protocol **v3**, discovery TXT v3 (both app versions must match). Removed the every-fourth-frame sample and fixed 50 ms cap. Each emulated guest frame is publishable; target 60 FPS wall clock, including when the linked cores accelerate. At most two video packets await `FRAME_ACK`; newer unsent frames replace stale ones. RTT-driven 60/30/20 target adaptation, plus a 5 s acknowledgment timeout, bound stale-video accumulation. Guest remains silent (no guest audio in this change). Status shows measured stream FPS/bandwidth and host RTT/target. Cable emulation architecture remains host-two-core GBA, not independent distributed lockstep; GBC LAN is still unsupported.

### Verification already completed

- `GameLibraryTest.java`: **26** JVM integrity/identity/migration checks passed (`library-fixtures-2`); renamed ROM dedup, preserved newer save, different hash separation, multiple old progress choice, live battery/instant preservation, failure not published, path traversal/symlink rejection, bounded Unicode names. The first test attempt assumed unspecified directory order and was corrected to choose by explicit filename; that initial fixture directory remains as failure evidence.
- `native-test.c` and `build-native-test.py` compile a separate arm64 CLI against the real built mGBA, SDL2, Android save/cheat/network sources. No app foreground or private user state is needed. Native GBA/GB cheat tests pass **92 checks** (`native-cheats-test2.log`), including actual test RAM writes, disabled behavior, invalid edit/replace preserving the list, append/replace, plain/Libretro import, exports, and loading persisted name/enabled state into a fresh core. These run only on independent ROM copies in `/data/local/tmp/mgba-stage6-20261117`.
- Real Wi-Fi **native-module** test ran host45 and guest32 in independent CLI processes, keeping phone32's Moonlight foreground alone. Logs `lan-host-normal.log` / `lan-guest-normal.log`: `linked cores=2`, most one-second guest receive windows ~59–60 FPS, bandwidth roughly 3.7–4.0 Mbit/s, usual host RTT ~10–19 ms. An actual transient RTT spike downshifted target to 30, then recovered to 60. Guest requested shared 4x then 1x; host logged both. Guest copied **3701 frames**, sent a right input edge, disconnected normally, and received/loaded current player-two state; both processes exited PASS. This validates native Wi-Fi stream/core/recovery behavior, **not** two final Android app surfaces rendering together or a new complete Pokemon trade. No new trade was performed.
- The CLI contains optional `MGBA_ACK_DELAY_MS` send-wrapper fault injection exclusively in the **test executable**, not production. It has not been run; do not claim a separate injected-delay test passed.
- Diagnostic APK builds `probe1`, `probe2`, `probe3` compile successfully with the external debug init script. `probe3` was installed on phone45 only so its app data could be preserved. Before that install, launching the old app showed the launcher with no game loaded (`before-stage6-45.png`); no in-memory game was discarded. `app-data45-before.tar` is being captured/verified before any library migration. Current phone32 package is **not debuggable**, contrary to the stage-five checkpoint; the user may have updated it themselves. Do not assume an old diagnostic app is still installed there.

### User-testing handoff

- Both final installations are verified below. The user now controls both phones; do not resume device input/testing or restore old stage-five/CLI test states over live progress.
- Follow up on the user's actual gameplay, cheat, and library reports. Android sources remain mostly untracked; ordinary git diff omits them. Preserve the entire directory and the final build's stage-five audio/pthread fixes.

### Completion record — installed on both phones

- Final APK: **`/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/mgba-android-zh-library-cheats-lan60.apk`**, also `mgba-final.apk` in this evidence directory. **1319923 bytes**, SHA-256 **`3a8f6b2adac00523eec1c719101a04148a1e67443dda3d37024eb10195faab98`**. `build-final.log`: **BUILD SUCCESSFUL in 16s**, 48 tasks; Release lint completed. Zip alignment and signatures v1/v2/v3 pass. Same local signing key as previous releases. Both pulled installed APK hashes match exactly and **neither package is debuggable** (`installed-final-verification.json`). App/build.gradle/version choices were not reset.
- Before updating each device, opening its prior app showed the launcher with **no loaded game**, so no in-memory play state was discarded (`before-stage6-45.png`, `before-stage6-32.png`). A temporary same-key diagnostic build allowed full app files/preferences tar backups before any new library migration: phone45 **496793088 bytes / 232 entries**, phone32 **637318656 bytes / 169 entries**. Both archives were parsed and verified. Existing ROMs, save files, slots, settings, and original import sources were not deleted or cleared. The final APK was then installed on both devices.
- Final native cheat verification is **98 checks**, superseding 92 above (`native-cheats-final.log`). Additional checks cover exporting/reimporting an empty list. Empty exports use a valid `!reset` marker, imported groups are bounded to 512 lines, and persistent backup/export names include time/PID to avoid restart collisions. Code/file processing now shares a UI busy guard, so an external open does not race a cheat edit. Checkbox focus no longer blocks row editing. File manager also exposes **旧版保留文件** for old backups/network records/cache. Chinese save documentation and `金手指与联机说明.md` describe the new library and cheat/stream behavior.
- Native Wi-Fi summary: **62 receive windows**, mean **58.53 FPS**, median **60.0**, range **30.2–60.7**, host RTT median **12.3 ms**, **3701 copied guest frames**. The lower windows include the actual congestion-adaptation episode. Shared 4x -> 1x requests and graceful latest-state return passed. See `network-results.json`. These are independent native CLI module results on the actual phones, not a controlled measurement of the final Android UI rendering path.
- After final install, the user personally opened both apps/games and was operating a link-room scene: phone45 displayed **POKEMON FIRE**, phone32 **POKEMON LEAF**, with acceleration active. Captures are correctly named `final-user-session45.png` and `final-user-session32.png`, **not launcher/test snapshots**. The user then said **“差不多，目前联机帧率上去了”**. This confirms their observed improvement through the Android apps; do not turn it into a claim that a new complete trade or long-session stability test was performed. No further device input was sent after this feedback.
- Source preservation: **3228 old files retained, zero missing; six new source/document files**. `preservation-check.json` records the 12 changed old files and six additions. Root CMake and stage-five SDL audio/main.h/sw-sdl2.c plus app/build.gradle retain baseline hashes. Android CMake adds only the cheat module to its source list and still contains the same `USE_PTHREADS` / `-pthread` flags. `git diff --check` passes. No clean/reset, broad config migration, or removal of existing UI occurred.
- Further interactive gameplay testing is deliberately left to the user. Remaining checks include a new complete trade, longer guest rendering/input sessions, cheat-format coverage in the user's actual ROM revisions, custom-path migration and lifecycle/provider edge cases. Guest audio remains absent; GBC LAN is not implemented. Managed-library recovery after manual deletion/corruption of ROM/manifest files needs separate hardening: originals/progress folders are retained, but catalog enumeration skips broken entries, and reimport can create a separate folder rather than automatically repairing that missing-ROM entry. Do not claim that recovery case is verified.

### Test-data cleanup

At the user's request, removed stage-six disposable JVM fixture directories/classes, the copied network test ROM, native test binary/object files, diagnostic probe APKs, aligned intermediate APK and pulled copies of the installed APK. Both phones' isolated `/data/local/tmp/mgba-stage6-20261117` test directories were removed after checking that no test process was running. Details and exact host paths are in `cleanup-20261117.json`; the old test-fixture and probe paths mentioned above are historical and no longer exist. Test sources, build scripts, logs, verification records, both app-data backup archives, actual game data, and the signed final APK remain. No app data or user save was deleted.

The user subsequently requested cleanup across the entire `mgba-build/testdata` directory. Removed diagnostic/probe, unsigned and aligned intermediate APKs, extracted build classes/libraries, and `test-rom-a.gba` after confirming it was byte-identical to retained `kdyghh.gba`: 83 items / 122.3 MiB. Exact paths are recorded in `cleanup-temporary-20261117.json` at the testdata root. Earlier references to removed probe APKs are historical; rebuild them if needed. Retained signed release APKs, app-data archives from all stages, state/save files, original and nonidentical ROMs, and diagnostic logs/screenshots. In particular, `test-rom-b.gba` was retained because its contents differ from the original ROM.

## 2026-11-18 — simpler file picker and named snapshots

- The launcher and file manager show 系统选择文件, 游戏库, and 最近使用. Additional sources such as app imports, folder grants, backups, and link recovery are under 更多位置. Recent files open newest first and can be searched.
- The game menu has 存档快照. Every 新建快照 creates an independent entry with its own name, time, and captured game frame. The list shows thumbnails and tapping an item opens a larger preview with load, rename, and export actions. Long-press a game in the library to open its snapshots directly. If a different game is running, the existing backup-before-switch flow runs first. Legacy numbered saves remain accessible through 旧版存档位.
- Each managed game's `Snapshots` folder holds stable UUID folders containing standard mGBA PNG savestates (`snapshot.ss`) and UTF-8 display names. New entries are published after both files are written. Renaming replaces only the display name. Named snapshots are kept with the game; the custom savestate path continues to control legacy and automatic state files. Saving and loading keep the configured extdata choices with a screenshot and timestamp always included when creating a named snapshot. Loading creates a rollback copy first.
- Verification: 18 JVM integrity checks, including 37 same-name snapshots, name changes with unchanged data and time, and failed writes not publishing. 47 host native checks covered real GBA and GBC snapshot save/load, exact screenshot pixels, failed-load rollback, and full-disk rejection. Android Release build and lint passed. ZIP alignment and v1/v2/v3 signatures verified.
- Signed Release `/home/debian/ai/chat-on-steroids/android-work/mgba-build/testdata/mgba-android-zh-snapshots.apk`, SHA-256 `0b6f8bb7d49638eaafffa99361629bdbb8a6ec49bffb177434c5e917136be058`. Build log `build-snapshots-20261118.log`. The app process was running on both phones, so installation and Android UI testing remain pending. No device input or app update was issued.

## 2026-11-20 — GitHub source sync

- Published the current Android code, including the named snapshots and simplified file manager, to `washsky/my-mGBA-android` on `main`, commit `c5da84059a526ab983809c38792a1f18eda9d0c2`. Local `main` tracks `personal/main` at that same commit, and `origin` still points to upstream mGBA. Android files are now tracked. This handoff is locally excluded alongside the existing ignored build output. No local APK, personal game data, or device evidence was included.
- Updated the public Android README, retained attribution and the SDL2 license notice, and verified a clean Android Release build from the exact published source tree with SDL 2.30.9, JDK 17, Gradle 8.7 and versionName 0.10.5. Build log: `mgba-build/sync-android-20261120.4pKqgTu3/build.log`. GitHub's temporary import branch was removed by the workflow after the push.

## 2026-11-29 — Optional backups, cheat editor, and developer tools

- The user designated `adb connect 192.168.2.45:15614` as the development target. This is the Redroid instance, distinct from the phone on port 5555. Install each small update on `192.168.2.32` (current ADB serial `192.168.2.32:5555`). Keep checks brief and leave interactive testing to the user unless asked for more.
- Cheat mutations offer separate, unchecked options for keeping the old cheat list and current progress. Named snapshot loads, legacy slot loads, external save imports, game switches and LAN startup offer an unchecked progress-backup choice. Failed loads still attempt an in-memory rollback. The network session's synchronization and recovery files are part of the protocol.
- The cheat editor pairs editable source with a synchronized view of physical lines and recognizes address/value pairs without flattening other code formats. Tools → 调试与 Lua offers CPU registers, a hex memory view, and single instruction stepping. The read-only Lua host has frame and logging bindings, a file picker, an example, and a stop action. It imposes an instruction and heap budget; switching games destroys the Lua state. GDB and the full desktop scripting API are future work.
- Release `0.10.5-android.2` (versionCode 2) built successfully and was installed on both specified targets without clearing app data. APK `mgba-build/testdata/mgba-android-zh-backups-cheats-lua.apk`, SHA-256 `e75198bf094283575506ae33685723c27615071370237ef673c0d216870f941d`. On 45 the CPU panel showed registers and memory, single stepping changed the register output, the Lua example started, logged and stopped, and the cheat editor showed both panes and unchecked backup options. On 32 the installation and version were checked without launching the app.


## 2026-11-29 — Name/code workspace and folded extra lines

- Replaced the cheat list/editor with a local HTML workspace based on the user's supplied kv-sync-editor.html styling and layout. The left source contains alternating name/code lines. The right view synchronizes those fields, categories, and per-group enabled checkboxes inside its operation column. Extra complete code lines are right-only and collapsed by default, including after reopening.
- Saving and applying submits all groups through the existing validated, atomic cheat import transaction. Per-ROM layout metadata retains left text, right-only extra lines, categories and enabled choices while the live list matches the saved baseline. Existing code-format directives are carried through the native list. Backup options remain unchecked and optional.
- Signed APK mgba-build/testdata/mgba-android-zh-cheat-workspace.apk, version 0.10.5-android.3 / versionCode 3, SHA-256 dc2463483583b07cf8006f9dce49018aab979bfcc94bbf0e012ae29127cb1c39. Installed on 192.168.2.32:5555 and debug target 192.168.2.45:15614. Release build and lint passed. A short browser check covered folding, independent right-only lines, synchronization and complete apply payload. The Android WebView rendered the workspace labels on 45. Gameplay and actual cheat effects are left to the user.

### 2026-11-29 follow-up — editor keyboard and swapping

- Removed both pane headings, the table header, and header-height padding. The scroll controls synchronize directly without header/row offset calculations.
- Added a per-group name/code swap button. The existing right-only extra code and enabled state stay associated with the group.
- AlertDialog now explicitly clears input-method blocking flags and gives the WebView focus. On debug target 192.168.2.45:15614, tapping the editor showed the software keyboard (mInputShown=true) and typed IMEcheck into an unsaved draft. A short browser check verified swapping and retained metadata.
- Release 0.10.5-android.4 / versionCode 4, APK mgba-build/testdata/mgba-android-zh-cheat-ime.apk, SHA-256 2518aa964737ea796dcad72ec7c76f67431a6c4c08dceecbdf851e706dffc22f. Build and signature checks passed.

### 2026-11-29 follow-up — automatic apply, locks and dynamic validation

- Removed categories and the save/apply button. Returning (including Android Back after the keyboard closes) saves the layout and applies valid groups according to their enabled state, without a backup prompt. Invalid groups persist in the per-ROM draft and are omitted from the live cheat list.
- Native action 9 validates each group in an isolated cheat device using the current platform parser, preserving format directives and checking incomplete multi-line instructions. A debounced, versioned callback updates pending/valid/invalid markers as source, extra lines or format changes; outdated callbacks are discarded. Valid means accepted code syntax, not a guarantee of matching the loaded ROM or intended gameplay effect.
- Right-pane controls include per-group locking and deletion. Locking protects the matching source range and right-side edits; bulk locking affects only currently verified valid groups. Deletion ignores the lock and offers separate, initially unchecked progress/cheat backup options. Failed deletion restores the draft.
- The left heading contains search and a wrapping Next locator; the right has a regular heading. Both content viewports have equal dimensions. Extra lines remain folded and right-only; group actions stay in the right pane's horizontally scrollable operation column.
- Brief checks: release build and APK signature passed; browser interaction check covered dynamic validity, equal panes, selective locks, protected source, search, deletion backup defaults and return-save. On 192.168.2.45:15614, typing 02000000 displayed invalid and appending :01 changed it to valid without leaving the editor. Screenshots are mgba-build/testdata/cheat-dynamic-invalid.png and cheat-dynamic-valid.png. The temporary disabled test group was removed before returning. No gameplay-effect test was performed.
- Installed 0.10.5-android.5 / versionCode 5 on 192.168.2.45:15614 and 192.168.2.32:5555 using install -r; app data was retained. Signed APK: mgba-build/testdata/mgba-android-zh-cheat-lock.apk. SHA-256: 28f30f40cad0eb99f5d3837f95695ffe8ec2345f96b6a5c12fb03e66fa125cf5. Build log: mgba-build/testdata/build-cheat-lock.log.

### 2026-11-29 follow-up — orphan roles, edit history and caret repair

- Restored the original orphan-default selector alongside the blank-line threshold, using Name/Code labels. Unpaired lines inherit this default and can override their role individually in the right pane. The default and overrides persist in the per-ROM draft. Old android.5 drafts migrate unused role metadata so the restored selector takes effect.
- Added Undo and Forward immediately after bulk locking. They retain source text, caret/selection and scroll state for the current editing session, including synchronized source edits from the right. Metadata objects retain later enable/lock/extra-line changes; undo cannot bypass a current lock. A new edit clears redo. History is bounded and resets after changing pairing defaults or completing a deletion/save transaction.
- Fixed the Enter/caret bug: lock checks now parse the previously accepted text directly instead of assigning the old and proposed values to the textarea on every input event. Accepted edits leave the live textarea and its IME composition untouched. Search Next now highlights the left source row and gutter even when focus stays in search; the highlight tracks textarea scrolling. The gutter scrolls by translating its inner rows, without scrolling the editor shell.
- A brief browser regression check passed orphan/default and threshold mapping, individual role toggling, middle-of-text Enter before/after validation, composition caret, undo/redo, current-lock protection, redo invalidation, left/right search highlights, equal viewport dimensions and saved default selection. Test log: mgba-build/testdata/cheat-editor6-check.log. No extended gameplay testing was performed.
- Release 0.10.5-android.6 / versionCode 6 built and passed APK signature verification. Installed with app data retained on 192.168.2.45:15614 and 192.168.2.32:5555; both package versions were checked. APK: mgba-build/testdata/mgba-android-zh-cheat-editor6.apk. SHA-256: 8fcbaa56b27856e337c458fee492e17d8cb8a28648e5c62675696430743ccba3. Build log: mgba-build/testdata/build-cheat-editor6.log.

### 2026-11-29 follow-up — pinned roles, exact search and folded source

- The user clarified that a locked line must keep its own Name/Code role, while still participating in pairing and occupying that role's position. Locks now persist physical-line roles as offsets from their metadata anchor. The parser walks every nonblank line, consumes pinned Name/Code slots and pairs neighboring unlocked rows accordingly; it never skips locked lines. Blank-gap and orphan-default selectors remain usable with locks present. Changing either re-evaluates unlocked rows without changing pinned roles. Older locks migrate on reopening. Deletion remaps any surviving pinned rows if a threshold change had split a previously locked group, and removes empty residual locks.
- The initial blank-line threshold is now 1. Existing saved threshold choices remain intact.
- Search Next highlights only the current matching character range through a text mirror aligned with textarea scroll and font metrics. Repeated matches on one physical line advance individually and wrap. It no longer paints the entire left row or gutter. Long horizontal matches are scrolled into view.
- A code-only orphan receives a generated internal name, Code (line N), when constructing the validation/apply payload. Its complete code, including right-only extra lines, goes through the existing core validator. It can therefore become valid and be enabled without entering a visible name. The original left text remains unchanged; applied/exported native cheat lists use the generated name.
- Added the folding toggle after Forward. Both panes hide blank rows and paired code rows, while orphan code rows remain visible and physical line numbers are retained. A folded left view allows visible names/orphans to be edited against the complete backing text and supports edit history and locks. Folding does not delete source or code. Searching hidden paired code automatically expands it for positioning. The display choice persists in the draft.
- Brief browser bridge-mock regression passed pinned roles and occupied slots, usable settings, orphan validation payloads, precise same-line search, folding with retained orphan code, folded edits/history, middle-of-text Enter, and deletion after splitting a locked group. Log: mgba-build/testdata/cheat-editor7-check.log. Native validation code is unchanged; actual gameplay effects remain for the user to test.
- Final Release 0.10.5-android.7 / versionCode 7 built and passed APK signature verification. Installed via install -r on 192.168.2.45:15614 and 192.168.2.32:5555; both package versions were checked and app data retained. APK: mgba-build/testdata/mgba-android-zh-cheat-editor7.apk. SHA-256: b50d5ea4e7d219863c7cfde8a87f5a8e379a0c1f737127219833fcc2f2d6b43b. Build log: mgba-build/testdata/build-cheat-editor7.log.

### 2026-11-29 follow-up — duplicate loading fix and folded duplicate groups

- Confirmed the cause of growth on restart: Android startup explicitly called mCoreAutoloadCheats, then mArgumentsApplyFileLoads called it again in its default branch. mCheatParseFile appends, so the second load duplicated the list, which normal cheat autosave could later persist. Startup now invokes the combined file-loading function only once, before automatic state restore. Backup creation was not the cause; the existing savestate-cheat restore already clears its target list.
- Read-only inspection on 192.168.2.32 found 40 groups in /sdcard/Android/data/com.gitsnup.mgbaandroid/files/Games/kdygqhdmy-8695e6d95636e603/kdygqhdmy.cheats, containing 6 unique full code blocks (8 distinct name/code/format tuples). The editor baseline also contained 40 groups. No device game file or progress was edited during inspection.
- Added Android deduplication after startup loads and cheat-bearing state restores, and before publishing imported/edited candidate lists. It compares the complete ordered code block, directives and relevant decoded operations/patch fields, preserving differently interpreted or different multi-line codes. It retains the earliest name and the union of enabled states. Existing duplicate files are repaired on their next normal game load when cheat autosave is enabled. Backup files are retained. Import limits are checked after deduplication.
- Cached editor baselines may differ only because native duplicates were removed; the bridge recognizes that case and retains the existing draft. Initial draft restore removes exact named duplicate records, merges their enabled/locked state and remaps physical anchors. Differently named aliases remain in expanded source. The WebView initializer is guarded against repeated completion callbacks.
- Folding now also groups identical complete code blocks with the same format and shows xN. Paired-code folding and orphan display remain. Full source is unchanged by folding. Combined enable, lock and confirmed delete act on every hidden peer, preventing enabled shadow copies; the delete confirmation states the peer count. Search reveals a hidden duplicate to position its exact match.
- Brief checks: browser bridge-mock test passed full-block/format matching, combined controls, exact draft dedup, alias retention, hidden-result search and repeat initialization. An isolated native executable linked against the actual release libmain.so ran on 192.168.2.45:15614: six repeated imports stayed at three unique synthetic groups, preserving enabled state and distinct multi-line/format cases. A temporary copy of the device-32 cheat file reduced from 40 to 6 groups and a second dedup removed nothing. Logs: mgba-build/testdata/cheat-editor8-check.log and cheat8-native-check.log. Temporary device test files, copied shared libraries, executable and copied user cheat fixture were removed; test sources/logs remain. No gameplay testing or user progress changes were performed.
- Release 0.10.5-android.8 / versionCode 8 built, APK signature verified, and installed with install -r on 192.168.2.45:15614 and 192.168.2.32:5555. Both package versions were checked. The user can open the game normally to run the new load cleanup; the install check did not launch their game. APK: mgba-build/testdata/mgba-android-zh-cheat-editor8.apk. SHA-256: e5db84e4ca3a9d6f3bf24a020d104c3601ef631114fe8683bc61de5bdaa01346. Build log: mgba-build/testdata/build-cheat-editor8.log.
