# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Users

The primary users are developers who run coding agents in herdr and need to check on ongoing work from an Android phone while away from their desk. They open wooloo mobile to see what needs attention, reply when needed, and open the terminal when they need to intervene directly.

## Product Purpose

wooloo mobile keeps remote coding work moving while the developer is away from their workstation. A successful check-in lets the user identify the right agent and understand its state, then respond in a composer or continue in the corresponding live terminal.

## Positioning

wooloo mobile is the Android companion to wooloo. It uses herdr's protocols over SSH to surface the spaces, agents, and terminals already running on a user's machine. It can take the user from an agent's attention notification to the corresponding pane, with the surrounding space available for context. [Project README](README.md)

## Operating Context

- Users connect to one or more reachable machines over direct SSH or through a Cloudflare Tunnel. They can create a profile manually or bring in connection details from wooloo's Remote Access QR code, an image, or a copied link. The in-app demo provides a simulated machine for users without a server. [First connection and remote access](README.md#install-and-first-connection)
- Navigation follows the user's existing work: machine, space, then agent or terminal. In the herdr TUI backend, a space is a herdr workspace. In Core mode, Android reads the named spaces from herdr-app metadata when available and resolves them against the live terminals. [Core space mapping](app/src/main/java/dev/herdroid/herdr/CoreStructure.kt)
- Users may switch between phone and desktop, share a terminal with another viewer, or lose connectivity mid-session. The app supports reconnecting and distinguishes cached status from live state. The available terminal controls depend on the backend and attachment mode. [Existing workflows](README.md#ux-highlights) · [Core acceptance](docs/release-readiness/herdr-core-android.md)

## Capabilities and Constraints

- On supported herdr TUI sessions, users can view agent state, send a multiline reply or quick input, open the live pane, and choose watch-only or take control when another client holds it. Android notifications can bring the user to a pane when an agent blocks or finishes. [Existing workflows](README.md#ux-highlights)
- The herdr TUI and herdr-core backends use their respective protocols. Core supports interactive terminal attachments and watch mode. Users can switch backends for a saved machine, and the app checks backend availability after SSH authentication. [Core acceptance](docs/release-readiness/herdr-core-android.md)
- Android 8.0 (API 26) is the minimum supported version. Live use requires a reachable SSH account and a compatible remote herdr backend. The app stores private keys and saved secrets with Android Keystore-backed encryption. Imported connection details open for review, and changing a saved destination or trusted keys requires explicit review. [Project README](README.md) · [Build configuration](app/build.gradle.kts)
- Preserve existing installs and access paths, including the `dev.herdroid` application ID for APK distribution, the `dev.wooloo.mobile` Play application ID, saved machines and credentials, and `herdroid://add-host` compatibility. [Naming and compatibility](README.md#naming-and-compatibility) · [Build configuration](app/build.gradle.kts)

## Brand Commitments

- The launcher and user-facing product name is **wooloo mobile**. Use **wooloo** for the desktop companion and **herdr** or **herdr-core** for the applicable upstream system. [Project README](README.md)
- Use **Machines** and **Spaces** as the app's navigation terms. A terminal or pane is the remote target a user opens, and an agent is the coding process associated with it when present. [Existing workflows](README.md#ux-highlights)

## Evidence on Hand

- The README contains screenshots of the spaces list, a space, the live pane, and connection states. [Screenshots](README.md#wooloo-mobile)
- The Core acceptance record documents emulator coverage on Android 8.0 and Android 16 for direct-SSH terminal workflows, including reconnect, watch mode, and full-screen programs. It records remaining gaps for Cloudflare and desktop layout coverage. [Core acceptance](docs/release-readiness/herdr-core-android.md)
- The shipped privacy policy is bundled and available offline in Settings. [Privacy policy](app/src/main/assets/legal/privacy.txt)

## Product Principles

1. **Make agent follow-up the shortest path.** Help users spot an agent that needs attention and respond from its context. Keep the live terminal close when the task calls for direct intervention.
2. **Keep remote context recognizable.** Use the server's names, ordering, and target identities so users can move between desktop and phone and recognize where their input will go.
3. **Communicate connection and control clearly.** Show whether information is current and whether the selected terminal can accept input. Preserve the user's place when a connection recovers where the backend permits it.
4. **Make trust decisions explicit.** Give users the connection details and server identity they need to review before connecting or reusing saved credentials with a changed destination.

## Accessibility & Inclusion

- The production machine, space, and agent lists are tested at system font scales of 100% and 200% in both light and dark themes. Agent state has labels in addition to color, and the lists support the reply action at large text sizes. [Device test coverage](docs/testing.md) · [Existing workflows](README.md#ux-highlights)
