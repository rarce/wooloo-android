# Android acceptance for herdr-core over SSH

For a Core session the app runs `hc connect --session` on an authenticated SSH exec channel. The TUI path uses its own session and `remote-api-bridge`. A Core-only machine can be empty and still be available. A successful SSH handshake alone does not establish that either backend works.

## Reproduce the live tests

Start a disposable Android emulator with ADB. From the repository root, provide unpacked Linux executables for herdr-core and Herdr TUI that match Docker's architecture; `scripts/test-stand/bin`, which git ignores, is the usual place (see its [README](../../scripts/test-stand/README.md)). Run once for each Core version under review.

```sh
scripts/test-core-emulator.sh /path/to/linux/hc /path/to/linux/herdr
```

The script installs both APKs on the emulator. It creates a temporary Ubuntu container, publishes SSH on a random localhost port, creates a disposable account, and pins the container's SSH fingerprint in the test profile. Each case uses a new named Core session. Only the mode-switch case starts a TUI server for that name. The host removes the container on exit. The test fixture seeds the saved profile directly, so this suite does not cover scanning a QR code or filling in the host editor.

| Test | What must be observed in the APK |
| --- | --- |
| `aTerminalTakesInputAndItsSize` | Through the app's own connection: input, `stty size` before and after a resize, a 400,000-byte burst, Ctrl-C, closing and attaching again. |
| `aWatcherFollowsWhoControlsTheTerminal` | A watching client follows the size set by the one in control. |
| `aDroppedConnectionComesBackToTheSameTerminal` | The network is cut with a line half typed: Offline shows, the app retries, reconnects by itself and the same line is finished once. Nothing typed while offline turns up later. |
| `aMessageWaitsForAnotherViewersDraft` | While another viewer's draft holds the message, the app claims neither success nor failure. Once the draft is cleared, the message arrives exactly once. |
| `cancelRetryAndChangeModeBothWays` | Cancel, retry, enter TUI, then switch to Core and back on the same saved host. |
| `authenticationFailureCanBeRetried` | A rejected password shows the authentication error; the valid credential then opens Core. |
| `connectsWithDeviceGeneratedEd25519Key` | Authorize a device-generated Ed25519 public key, remove the saved password and open a new SSH connection. |

`CORE_TEST_CASES` takes a space-separated list of these names. CI skips them all, because they need a real Core: run them by hand before a release.

With `CORE_TEST_QUICK_TUNNEL=1` the dropped-connection case is left out: its relay is plain TCP.

Not covered against a real Core: a network that goes silent without closing, Core's one-minute wait for a draft running out, a cut while a message is held, Core missing for a while, vim and less, rotation, and opening from a notification.

The app used other screens for Core until December 12, 2026 (`31eb08e`). The tests written for them kept being skipped in CI and all 16 failed when run on December 24, 2026, so they were replaced by new ones, listed above. Everything below is the record of those earlier runs, and names tests and screens that no longer exist.

## Findings from the November 30, 2026 run

| Android emulator | Core 0.1.21 | Core 0.1.22 |
| --- | --- | --- |
| 8.0 (API 26) | 9/9 passed | 9/9 passed |
| 16 (API 36.1 system image) | 9/9 passed | 9/9 passed |

Each cell used a fresh Linux ARM64 container with OpenSSH and Herdr TUI 0.9.5. The instrumented app was the debug build. Debug and unsigned release both compiled. JVM results were 393 passed and eight opt-in cases skipped (two SSH, two Cloudflare, four screenshots). Both coverage gates and lint passed. The 11 general device cases passed on each Android version. The nine live cases were skipped in each offline device run and executed separately against Docker.

* Android activity recreation on a two-terminal session originally selected the first terminal again. Android now restores the selected address and unsent editor text for the same remote profile. The SSH interruption case separately checks the selected address after a real reconnect.
* A Core read failure previously shared an error field with command failures and a successful poll left it on screen. Read errors now clear on a successful poll. During the outage the app disables command entry for the stale view.
* A second attached viewer can legitimately delay delivery. A server-side probe on 0.1.22 took 11.58 seconds to acknowledge a send while the other viewer held a draft. Android previously budgeted eight seconds for every RPC. It now budgets 75 seconds for sends and warns that delivery is unconfirmed if that deadline expires. Both the old and updated Android APKs completed the twelve-second peer test. The observed server timing motivated the change.
* An early API 26 run timed out waiting for the key-provisioning command's output. The isolated rerun authenticated with the key. The instrumented sender now waits for an enabled button and invokes its Compose click action, avoiding a coordinate race while the keyboard moves. Physical touch with every keyboard remains outside this suite.

The API 26 general suite also exposed two issues in the test harness. The keyboard test now requests notification permission only on Android 13 or newer. The import-retry test now removes the dialog on dismissal, as the production screen does. In the actual API 26 APK, an invalid key produced the expected error and an ephemeral valid Ed25519 key imported successfully.

## Interactive Core terminal (earlier screens)

The app offers Commands, Live terminal and Watch after choosing Core. Commands uses line-oriented sends and reads the last 100 history lines. Live terminal opens a framed `terminal.attach` stream through an SSH exec running `hc connect`. Android returns flow-control credit after consuming output, forwards keyboard input and reports its measured terminal size. Watch attaches in observe mode and follows the remote size. The terminal catalog refreshes on Core events while a stream is open. [Core protocol specification](https://github.com/herdrdev/herdr-core/blob/master/schema/README.md)

The original 36-case matrix above covers command-mode behavior. For interactive acceptance use `CORE_TEST_CASES='fullScreenProgramsAndFlowControl watchLeavesSecondViewerInControl reconnectToLiveVim'`. These cases check a 400,000-byte burst, a foreground process interrupted by Ctrl-C, editing and saving in vim, paging with less, shell restoration, terminal dimensions reported by stty, a second viewer and recovery of an unsaved vim buffer after an SSH disconnect.

The SSH fixture can also run through a temporary Cloudflare Quick Tunnel by setting `CORE_TEST_QUICK_TUNNEL=1`. Authenticated Cloudflare Access domains and Wooloo desktop Spaces, tabs and splits require separate coverage.

### Interactive results

The three interactive cases passed over direct SSH on all four combinations of API 26 and 36.1 with Core 0.1.21 and 0.1.22 (12/12). Each reconnect cut the disposable account's SSH connection while vim held an unsaved edit. The app reattached and saved the original buffer. A separate display rotation case, `rotatedDisplayResizesLiveTerminal`, compared the Android grid with remote `stty size` and passed on both Android versions with Core 0.1.22 (2/2).

On API 36.1 with Core 0.1.22, the two-viewer test passed through a real Cloudflare Quick Tunnel. The full-screen case also reached shell restoration through Cloudflare, then timed out at the original rotation assertion. The replacement rotation test passed over direct SSH. A subsequent Quick Tunnel hostname resolved on the public resolver while the host resolver failed. After updating the fixture to probe the emulator-resolved address, Cloudflare rejected both new tunnel requests with HTTP 429. The complete interactive and reconnect matrix through Cloudflare remains unverified.

Final build checks passed for debug, unsigned release, Android lint and both coverage gates. The JVM suite reported 397 passed and eight opt-in skips (SSH, Cloudflare and screenshots). The offline device suite skips the 13 cases that require a Docker fixture. An initial API 36 run timed out at the retry dialog dismissal assertion. After updating the test to invoke the button's Compose action and read dismissal on the UI thread, all 11 general cases passed on each emulator.
