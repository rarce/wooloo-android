# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

wooloo mobile is a single-module (`:app`) native Android client (Kotlin + Jetpack Compose) for
[herdr](https://github.com/herdrdev/herdr), a terminal multiplexer for coding agents. It talks to herdr
entirely over one SSH connection (sshj) by running herdr's own CLI subcommands on exec channels. Nothing is
installed server-side. Tested against herdr 0.9.3.

Requires JDK 17+ and Android SDK 36 (minSdk 26).

## Commands

```bash
./gradlew assembleDebug                                    # APK → app/build/outputs/apk/debug/
./gradlew testDebugUnitTest                                # all JVM/Robolectric unit tests
./gradlew testDebugUnitTest --tests '*KeyEncoderTest*'     # single test class
./gradlew testDebugUnitTest --tests 'dev.herdroid.terminal.TerminalEmulatorTest.someMethod'

# Live Cloudflare tunnel check (skipped unless set): cloudflared tunnel --url ssh://localhost:22
HERDROID_CF_TUNNEL_HOST=name.trycloudflare.com ./gradlew testDebugUnitTest --tests '*CloudflareTunnelSocketTest*'

# Re-render docs/screenshots/*.png (Robolectric native graphics; skipped unless -Pscreenshots)
./gradlew testDebugUnitTest -Pscreenshots --tests '*ScreenshotsTest*'

# End-to-end against a real herdr over SSH (skipped unless HERDROID_E2E_HOST is set).
# Appends a generated test key to the given authorized_keys file.
HERDROID_E2E_HOST=127.0.0.1 HERDROID_E2E_PORT=2222 HERDROID_E2E_USER=herd \
HERDROID_E2E_AUTHORIZED_KEYS=/home/herd/.ssh/authorized_keys \
./gradlew testDebugUnitTest --tests '*HerdrEndToEndTest*'
```

`-PappVersion=X.Y.Z` sets the version (and enables self-updates); `-PupdateFeedUrl=https://…` points at
another update feed. `-Pplay` builds the Google Play app (`bundleRelease -Pplay -PappVersion=X.Y.Z`): package
`dev.wooloo.mobile`, never self-updating, with `src/play/AndroidManifest.xml` removing `REQUEST_INSTALL_PACKAGES`
and the update receivers. Tagged releases also upload the Play AAB to the internal track and then put it on closed testing (Alpha)
with `scripts/play_promote.py` (`build-play` and `play` jobs, protected `play` environment); see `docs/play.md`. `-ProbolectricDeps=<dir>` points Robolectric at pre-downloaded android-all jars for offline runs. There is no
lint/format tooling configured beyond `kotlin.code.style=official`. Dependencies are in `gradle/libs.versions.toml`.

## Architecture

### Protocol layer (`herdr/`, `ssh/`)

- `SshSession` wraps one sshj transport (TOFU host keys, key/password/keyboard-interactive auth) and hands out
  exec channels. Everything else multiplexes over it. Its sockets set `TCP_NODELAY`
  (`NoDelaySocketFactory`): without it a key already checked against the screen can wait about 200 ms and answer a newer question.
- `HostProfile.transport` is `SSH` (TCP) or `CLOUDFLARE`: then `CloudflareTunnelSocketFactory` gives sshj a
  `CloudflareTunnelSocket`, an OkHttp WebSocket to `wss://<hostname>/` whose binary messages are the raw SSH
  stream (what `cloudflared access ssh` does). The port is ignored (known hosts use 443). Optional Cloudflare
  Access service token: `accessClientId` in the profile, secret under `SecretStore.accessSecretKey(hostId)`.
  `hostKeyFingerprints` are pinned keys trusted without the TOFU prompt.
- Commands run on a `RemoteShell`: `SshSession`, or `demo/DemoShell` for a profile with `demo = true`. The demo
  machine is `DemoHerdr`, a herdr simulated in memory that answers the same `RemoteCommand` lines (API bridge,
  terminal sessions, `$HOME`, directory listing, host probe, uploads) with scripted agents, so everything above
  `HerdrConnection` runs unchanged and offline. It's offered on the empty machine list and in Settings
  (`HostRepository.demo()`), has nothing to edit, never matches `herdroid://` links and shows no agent quotas.
  Store reviewers use it, so keep it working without a network.
- `RemoteCommand` builds every remote command line. It wraps herdr invocations in `/bin/sh -c` and probes a list
  of install locations (non-interactive SSH often lacks `~/.local/bin` on PATH), exiting 127 with
  `NOT_FOUND_MESSAGE` if herdr isn't found — that's how `HerdrNotFoundException` / `FailureKind.HERDR_MISSING`
  are detected. Any new remote invocation should go through `RemoteCommand.herdr(...)` and `shellQuote`.
- `HerdrApi` speaks herdr's newline-delimited JSON socket API via `herdr --session <s> remote-api-bridge`.
  **herdr serves exactly one request per socket connection**, so each `request()` opens a fresh exec channel
  (concurrency-limited by a semaphore). `subscribe`/`subscribeRaw` keep a channel open for `events.subscribe`.
- `TerminalStream` runs `herdr terminal session control|observe <pane>`; herdr renders the pane server-side and
  streams NDJSON `terminal.frame` records (base64 ANSI). Input/resize/scroll/mouse/release go back as NDJSON on
  stdin. `TerminalEvent.Closed` reasons are parsed to detect "needs `--takeover`" / "was taken over".
- `CoreSession` speaks to herdr-core machines. There, `terminal.send` is only for messages and commands: it pastes the
  text, presses Enter, and is refused while the agent asks something. Keys and answers go through a short attach without
  a size (`CoreSession.keys`), and an answer's prompt is checked on it right before the write. Don't use `terminal.keys`:
  it holds the keys until nobody has typed for about 3 s and then presses them into whatever is up.
  The turn that an answer is checked against comes from a `terminal.get` sent right behind the `terminal.read`; Core
  answers both at once, so match replies by id.
- `Models.kt` holds the kotlinx.serialization models; decode with the shared lenient `herdrJson` instance.

### Connection layer (`connection/`)

- `HerdrConnection` owns one host: SSH lifecycle, reconnect with backoff, `ConnectionStatus` state machine,
  `FailureKind` classification of errors, and interactive `UserPrompt`s (host-key confirmation, password) that
  suspend on a `CompletableDeferred` until the UI calls `answer()`.
- **State model (follows herdr's recommendation): events only invalidate; `session.snapshot` is authoritative.**
  Lifecycle events and per-pane `pane.agent_status_changed` subscriptions just `requestRefresh()` into a
  conflated channel; a refresh worker fetches a snapshot and `applySnapshot` diffs old vs. new to emit
  `AgentAlert`s (blocked/finished) and update which panes are subscribed. Mutations go through
  `connection.action { ... }`, which refreshes afterwards.
- `ConnectionManager` holds a `StateFlow<Map<hostId, HerdrConnection>>` (multiple hosts can be live at once) and
  syncs `service/ConnectionService` (foreground service keeping connections alive). `WoolooMobileApp` triggers
  `onNetworkAvailable()` to skip pending backoff. `Notifier` posts agent alerts; `AppForeground` tracks visibility.

### Terminal rendering (`terminal/`, `ui/terminal/`)

- `TerminalEmulator` parses ANSI from frames into a cell grid (`TerminalModel`); `CharWidth` handles wide chars.
- `KittyGraphics` holds the images programs show over placeholder cells; a tap on one opens `TerminalImageDialog`.
  herdr-core's paint on attach brings the cells but not the images (herdr-core#234), so a screen reset keeps them and
  `HerdrConnection.keptImages` keeps those of panes that were left.
- `TerminalView` is a Canvas renderer plus the IME bridge (turns keyboard composition into keystrokes) and
  gestures (scroll → herdr scrollback, pinch → resize remote pane, tap → mouse click).
- On herdr-core the server doesn't scroll. A drag sends the wheel or arrows only if the program asked for them
  (`ScrollInput`). On the primary screen (Antigravity's chat, shells) a drag up reads the history instead: a second,
  watching attach with `history` (`HerdrConnection.readHistory`), which `TerminalView.showHistory` shows as a still, tall
  screen until the user is back at its end or types.
- `KeyEncoder` maps keys/modifiers to terminal byte sequences. `TerminalController` ties a `TerminalStream`
  to the emulator and exposes `PaneState` (`WaitingForLayout`, `Opening`, `Live`, `Busy` when another client
  controls the pane, `Offline`, `Closed`) to `TerminalScreen`.

### Updates (`update/`)

- `AppUpdater` updates the app from GitHub releases without the Play Store: it reads `update.json` from
  the latest release, downloads the APK (size + SHA-256 checked by `UpdateHttp`), verifies package, version
  and signer, and installs through `PackageInstaller` (`UpdateInstallReceiver` gets the outcome). Only
  builds made with `-PappVersion=X.Y.Z` have `BuildConfig.UPDATES`. `.github/workflows/release.yml` builds,
  signs and publishes on a `vX.Y.Z` tag. Details and the pending setup steps: `docs/updates.md`.

### App wiring, data, UI

- No DI framework and no ViewModels: `WoolooMobileApp` constructs singletons (`HostRepository`, `SshKeyManager`,
  `SecretStore`, `KnownHostsStore`, `Notifier`, `UiPreferences`, `ConnectionManager`) and composables reach them
  via `LocalContext.current.app`.
- `WoolooMobileApp` replaces Android's stripped "BC" provider with full BouncyCastle at startup — sshj needs it for
  Ed25519/X25519. Tests that touch SSH crypto do the same in setup.
- Persistence is JSON files under `filesDir/store` (written via `writeAtomically`). Private keys and saved
  passwords live only in `SecretStore` (Android Keystore–encrypted), keyed by `SecretStore.privateKey(id)` /
  `passwordKey(hostId)` — never in the JSON profiles.
- Navigation is a single Compose `NavHost` in `ui/WoolooMobileRoot.kt` and mirrors herdr's hierarchy: hosts → session
  (the host's spaces, i.e. herdr workspaces) → space (its agents, tabs, shells) → terminal, plus scan/edit/keys/settings.
  Spaces are the top-level unit, as in herdr's sidebar: don't surface agents across spaces outside of alerts. The
  terminal's switcher and swipe stay within the current space; jumping to another space's agent goes through that
  space so back walks up the hierarchy. Notification taps arrive as `OpenRequest`s (host, space, pane) from
  `MainActivity` and deep-link the same way.
- `herdroid://add-host?…` links (wooloo's QR code) are parsed by `data/HostLink` and open the host editor
  prefilled (the raw link travels base64url-encoded in the `edit` route). A Cloudflare link matching a saved
  machine's label + user + session updates that machine. Links never connect by themselves. Editing an existing
  destination, account, Access client ID, pinned keys or herdr executable requires the `HostSaveReview` confirmation before saving
  or connecting. Approval binds the exact profile, credential drafts and action and stays only in memory.
- Password and Access secret drafts in `HostEditScreen` use `remember`, not `rememberSaveable`: recreation clears
  the drafts and any pending trust review, while restoring non-secret edits and keeping encrypted vault entries.
- `ScanQrScreen` reads QR codes with lifecycle-bound CameraX and the bundled ML Kit decoder; camera permission
  is requested on entry. Photo picker and pasted links also use `HostLink` and the same editor route. Only a
  valid machine link is accepted, once; **Connect** saves the imported details and starts the existing SSH flow.
