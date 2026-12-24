---
name: wooloo mobile
description: Native Android design system for checking on herdr agents and opening their terminals.
colors:
  primary: "#16212A"
  on-primary: "#FFFFFF"
  surface: "#E9EEEA"
  surface-container: "#FFFFFF"
  surface-container-high: "#F3F6F4"
  surface-container-highest: "#E2E8E4"
  on-surface-variant: "#55655F"
  outline: "#74827C"
  outline-variant: "#CBD5D0"
  secondary: "#1C69B4"
  tertiary: "#B85A00"
  tertiary-container: "#FBE1C8"
  on-tertiary-container: "#4A2400"
  error-container: "#F9DEDC"
  on-error-container: "#410E0B"
  blocked: "#D20F39"
  done: "#137C83"
  working: "#AD6A0C"
  idle: "#3A8A25"
  unknown: "#7C7F93"
  dark-primary: "#E9EDE8"
  dark-surface: "#141D21"
  dark-surface-container: "#1D292E"
  dark-surface-container-high: "#24323A"
  dark-surface-container-highest: "#2C3A40"
  dark-on-surface-variant: "#8FA09A"
  dark-outline: "#7A8B85"
  dark-secondary: "#67B0F0"
  dark-tertiary: "#F59A3C"
  dark-tertiary-container: "#4A3216"
  dark-on-tertiary-container: "#FFDDB8"
  dark-error-container: "#4A1C17"
  dark-on-error-container: "#FFDAD4"
  dark-blocked: "#F38BA8"
  dark-done: "#94E2D5"
  dark-working: "#F9E2AF"
  dark-idle: "#A6E3A1"
  dark-unknown: "#7F849C"
  terminal-background: "#0F171B"
  terminal-selection: "#67B0F066"
typography:
  headline-medium:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "28px"
    fontWeight: 700
    lineHeight: "34px"
  title-large:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "20px"
    fontWeight: 700
    lineHeight: "26px"
  title-medium:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "17px"
    fontWeight: 500
    letterSpacing: "0px"
  title-small:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "15px"
    fontWeight: 700
    letterSpacing: "0px"
  body-large:
    fontFamily: "Atkinson Hyperlegible Next"
    lineHeight: "23px"
    letterSpacing: "0px"
  body-medium:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "15px"
    lineHeight: "21px"
    letterSpacing: "0px"
  body-small:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "13px"
    lineHeight: "18px"
    letterSpacing: "0px"
  label-large:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "15px"
    fontWeight: 700
    letterSpacing: "0px"
  label-medium:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "13px"
    fontWeight: 500
    letterSpacing: "0px"
  label-small:
    fontFamily: "Atkinson Hyperlegible Next"
    fontSize: "12px"
    fontWeight: 500
    letterSpacing: "0px"
  mono-small:
    fontFamily: "Atkinson Hyperlegible Mono"
    fontSize: "12px"
rounded:
  miniature-tile: "4px"
  pane-tile: "10px"
  terminal-control: "12px"
  list-group: "14px"
  composer-field: "20px"
spacing:
  inline-gap: "4px"
  control-gap: "8px"
  row-gap: "10px"
  list-inset-block: "12px"
  list-inset-inline: "16px"
components:
  session-list-row:
    backgroundColor: "{colors.surface-container}"
    textColor: "{colors.primary}"
    rounded: "{rounded.list-group}"
    padding: "8px 4px 8px 14px"
  session-list-row-focused:
    backgroundColor: "{colors.surface-container-high}"
  status-pill-blocked:
    backgroundColor: "{colors.blocked}"
    textColor: "{colors.on-primary}"
    typography: "{typography.label-medium}"
    padding: "3px 10px"
  pane-preview-tile:
    typography: "{typography.label-medium}"
    rounded: "{rounded.pane-tile}"
    padding: "6px 8px"
  pane-switcher-chip:
    backgroundColor: "{colors.surface-container}"
    textColor: "{colors.primary}"
    typography: "{typography.label-large}"
    rounded: "{rounded.terminal-control}"
    height: "40px"
    padding: "0px 12px 0px 4px"
  pane-switcher-chip-selected:
    backgroundColor: "{colors.surface-container-highest}"
  quick-answer-focused:
    backgroundColor: "{colors.blocked}"
    textColor: "{colors.on-primary}"
    typography: "{typography.label-large}"
    rounded: "{rounded.terminal-control}"
    height: "44px"
    padding: "0px 10px"
  composer-field:
    textColor: "{colors.primary}"
    rounded: "{rounded.composer-field}"
  composer-send:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
  connection-banner-offline:
    backgroundColor: "{colors.tertiary-container}"
    textColor: "{colors.on-tertiary-container}"
    padding: "10px 16px"
  connection-banner-failed:
    backgroundColor: "{colors.error-container}"
    textColor: "{colors.on-error-container}"
    padding: "10px 16px"
---

# Design System: wooloo mobile

## Overview

**Creative North Star: “Herdr’s sidebar on a phone”**

The interface carries the order and state marks of herdr’s sidebar into a touch-first Android hierarchy. Machine, space, and agent names keep their place as remote work changes. Rows let users scan for an agent’s status and reply from the list, with a larger pane preview where the arrangement of terminals matters.

The app uses neutral Material 3 surfaces, clearly labeled actions, and legible technical text. Herdr’s status colors carry attention across lists, pane previews, and the terminal header. In a live pane, the remote text grid gets the available space between the pane switcher and terminal controls.

**Key characteristics**

- Server-ordered lists with a neutral focus rail.
- Status marks and words that remain recognizable across screens.
- Pane previews whose proportions come from the remote tab layout.
- Light and dark Material schemes, with a dedicated dark terminal screen.

Frontmatter uses `px` for portable previews. Read layout values as Compose `dp` and type values as the nominal `sp` values at default font scale. Component color references use light-scheme roles. Compose resolves those roles from the active scheme and uses the dark scheme on the terminal screen. [DESIGN.md token format](https://raw.githubusercontent.com/google-labs-code/design.md/main/docs/spec.md)

## Colors

- **Primary and text.** Ink in light mode and Wool in dark mode carry primary text and the fill for Material primary actions. Selected containers are neutral. On-surface-variant (Moss or Mist) carries secondary text and the focus rail. [`Theme.kt`](app/src/main/java/dev/herdroid/ui/theme/Theme.kt)
- **Ground and containers.** Meadow or Pasture Night is the app ground. Groups sit on white or Corral, focused rows on `surfaceContainerHigh`, and selected pane switcher chips on `surfaceContainerHighest`. Dividers use `outlineVariant`. [`SessionListRow.kt`](app/src/main/java/dev/herdroid/ui/components/SessionListRow.kt) · [`TerminalScreen.kt`](app/src/main/java/dev/herdroid/ui/terminal/TerminalScreen.kt)
- **Accents and recovery.** Sky and Sky Day provide a cool secondary accent. Lantern and Lantern Day provide warm emphasis, including the watching indicator. Reconnect banners use the tertiary container pair, failures use the error container pair, and initial connection uses a high surface. [`Theme.kt`](app/src/main/java/dev/herdroid/ui/theme/Theme.kt) · [`ConnectionBanner.kt`](app/src/main/java/dev/herdroid/ui/components/ConnectionBanner.kt)

| Agent state | Color family | Treatment |
| --- | --- | --- |
| Blocked | Red or rose | Solid status pill and pane tile |
| Done | Teal | Solid status pill and pane tile |
| Working | Yellow to ochre | Outlined pill, with a 12% fill and a full-strength outline on the pane tile |
| Idle | Green | Ring and plain label, green tile outline |
| Unknown | Gray | Small dot and plain label, gray tile outline |

Light-mode state colors are herdr's Catppuccin Latte hues, darkened so that working, idle and unknown marks, the working pill border (`outline`) and the selected switcher chip border reach at least 3:1 on every light ground. In dark mode, unknown uses Mocha overlay1 and the outline is a dimmer Mist, so they also reach 3:1 on every dark ground. Solid status fills use white foreground in light mode and Pasture Night in dark mode. Grouped lists use marks and readable labels for all five states. The dot and symbol preferences apply to these marks. The terminal screen selects dark chrome and the terminal renderer supplies its own ground, cursor, selection, and ANSI colors. [`Status.kt`](app/src/main/java/dev/herdroid/ui/components/Status.kt) · [`TerminalScreen.kt`](app/src/main/java/dev/herdroid/ui/terminal/TerminalScreen.kt) · [`TerminalTheme.kt`](app/src/main/java/dev/herdroid/terminal/TerminalTheme.kt)

## Typography

Atkinson Hyperlegible Next is the app face at weights 400, 500, and 700. Use the Material roles for headings, row titles, body copy, labels, and actions. Use Atkinson Hyperlegible Mono for technical strings such as paths and host details. The terminal grid uses Android’s system monospace with its own user-adjustable sizing. The text size preview in Settings uses that same font. [`Theme.kt`](app/src/main/java/dev/herdroid/ui/theme/Theme.kt) · [`TerminalView.kt`](app/src/main/java/dev/herdroid/terminal/TerminalView.kt)

| Role | Use |
| --- | --- |
| `titleLarge` | Screen title |
| `titleMedium` | Machine, space, and agent names, plus composer title |
| `titleSmall` | Section labels and tab headings |
| `bodyMedium`, `bodySmall` | Readable descriptions, task snippets, and connection details |
| `labelLarge`, `labelMedium`, `labelSmall` | Actions, status pills, tab context, and metadata |
| `MonoSmall` | Compact machine metrics and quota timestamps |

## Layout

- Machines, Spaces, and the space detail use a phone-first single column under a Material top app bar. The session and space lists use 16 dp side insets and 12 dp top and bottom content padding. Grouped rows have a 64 dp minimum height, 8 dp vertical padding, and a 10 dp gap between major row elements. [`SessionScreen.kt`](app/src/main/java/dev/herdroid/ui/session/SessionScreen.kt) · [`SpaceScreen.kt`](app/src/main/java/dev/herdroid/ui/session/SpaceScreen.kt) · [`SessionListRow.kt`](app/src/main/java/dev/herdroid/ui/components/SessionListRow.kt)
- Agent rows place the status beneath the name above 1.3× font scale. Machine, session, and space bars grow with system text size. The terminal header allows a two-line title above 1.3× font scale or below 360 dp screen width. Its host metrics stay on one line beside the title at every font scale, in a 150 dp slot (124 dp in those cases). Readings that do not fit are dropped by priority (the agent's remaining quota, then CPU, RAM and GPU), and the metrics never take a row of their own. The production list checks cover normal and 200% font scale in both themes. [`SpaceScreen.kt`](app/src/main/java/dev/herdroid/ui/session/SpaceScreen.kt) · [`TerminalScreen.kt`](app/src/main/java/dev/herdroid/ui/terminal/TerminalScreen.kt) · [Device testing](docs/testing.md)
- The activity runs edge to edge. The terminal dedicates remaining height to output, with a horizontally scrolling pane switcher above it and context-dependent quick answers and extra keys below it. The reply sheet accounts for system bars and the keyboard. [`MainActivity.kt`](app/src/main/java/dev/herdroid/MainActivity.kt) · [`TerminalScreen.kt`](app/src/main/java/dev/herdroid/ui/terminal/TerminalScreen.kt) · [`Composer.kt`](app/src/main/java/dev/herdroid/ui/components/Composer.kt)

## Elevation & Depth

Grouped lists and the terminal use tonal surfaces, fine dividers, and outlines to establish hierarchy. Focus in herdr is a 2 dp neutral rail on a slightly higher row surface. The active pane adds a neutral outline in the miniature and a higher container in the switcher. Modal sheets and dialogs use Material layering. The connection banner expands and collapses vertically, and forward navigation slides and fades while Back fades. [`SessionListRow.kt`](app/src/main/java/dev/herdroid/ui/components/SessionListRow.kt) · [`LayoutPreview.kt`](app/src/main/java/dev/herdroid/ui/session/LayoutPreview.kt) · [`WoolooMobileRoot.kt`](app/src/main/java/dev/herdroid/ui/WoolooMobileRoot.kt)

## Shapes

- List groups round their outside corners at 14 dp. Interior rows share an inset divider and square adjoining edges.
- Pane previews use 4 dp corners in miniatures and 10 dp on the full-width preview. Pane switcher chips and quick answers use 12 dp corners. Terminal keycaps use 10 dp corners.
- Status pills round to half the available height. The composer’s outlined field uses 20 dp corners. Connection banners span the width as rectangular strips. [`SessionListRow.kt`](app/src/main/java/dev/herdroid/ui/components/SessionListRow.kt) · [`LayoutPreview.kt`](app/src/main/java/dev/herdroid/ui/session/LayoutPreview.kt) · [`ExtraKeysBar.kt`](app/src/main/java/dev/herdroid/ui/terminal/ExtraKeysBar.kt) · [`Composer.kt`](app/src/main/java/dev/herdroid/ui/components/Composer.kt)

## Components

**Grouped list row.** A leading mark, icon, or miniature anchors a title and secondary details. The row opens the target and can carry a separate trailing reply or overflow action. The neutral rail and `Focused in herdr` semantics identify server focus independently of the status mark. [`SessionListRow.kt`](app/src/main/java/dev/herdroid/ui/components/SessionListRow.kt) · [`SpaceScreen.kt`](app/src/main/java/dev/herdroid/ui/session/SpaceScreen.kt)

**Machine actions.** The Machines app bar puts QR scan, SSH keys, and Settings at the top. Once a machine exists, the extended `Add machine` button uses the Material primary role. The first-run empty state provides the setup actions in the content area. [`HostsScreen.kt`](app/src/main/java/dev/herdroid/ui/hosts/HostsScreen.kt)

**Status mark and pill.** Use `StatusLabel` in a row and `StatusPill` where one agent is the subject, such as a terminal header or composer. The pill pairs an 8 dp drawn mark with its label and uses 3 dp vertical and 10 dp horizontal padding. Symbols mode uses a cross for blocked, a half-filled circle for working, and a check for done. [`Status.kt`](app/src/main/java/dev/herdroid/ui/components/Status.kt)

**Pane preview and switcher.** `TabMiniature` previews the tab’s remote split geometry. The full-width `LayoutPreview` uses labeled tiles with 4 dp gaps, a 2 dp outline on the focused pane, and a bounded aspect ratio from 1.6 to 3.2. A tile opens its pane in the interactive preview. In the terminal, switcher chips have a minimum visual height of 40 dp and touch targets of at least 48 dp. They group panes by tab, keep the current pane visible, and use a neutral fill and outline for selection. [`LayoutPreview.kt`](app/src/main/java/dev/herdroid/ui/session/LayoutPreview.kt) · [`TerminalScreen.kt`](app/src/main/java/dev/herdroid/ui/terminal/TerminalScreen.kt)

**Reply composer and send.** A Material bottom sheet pairs the agent or shell name with quick-reply chips, which wrap onto further lines rather than scroll, and a multiline outlined field. The field grows from 56 dp to 220 dp and can show a leading attachment action. The filled send button sits beside it and shows a progress indicator in place of the send icon while sending. Failure feedback stays with the draft. A draft, with its images, survives closing the sheet and is kept in memory only, until it is sent, its pane closes or the app’s process ends. A send that fails after the sheet closed is reported in a snackbar. [`Composer.kt`](app/src/main/java/dev/herdroid/ui/components/Composer.kt)

**Answering from the composer.** Opened from a space, the sheet shows a blocked agent's whole question above its numbered answers, or no answers at all. When any part can't be read or is hidden, it offers `Open terminal to answer`, and only Esc and Ctrl‑C stay enabled among the keys. Opened from the terminal, which has the prompt right behind it, the sheet shows an excerpt in a rounded panel, with the first and last three lines when it is longer than six. Never use the excerpt in a space. Beside a numbered menu, both leave out the `y` and `n` keys. [`Composer.kt`](app/src/main/java/dev/herdroid/ui/components/Composer.kt) · [`SessionActions.kt`](app/src/main/java/dev/herdroid/ui/session/SessionActions.kt) · [`PromptOptions.kt`](app/src/main/java/dev/herdroid/ui/terminal/PromptOptions.kt)

**Terminal quick answers and extra keys.** Numbered answers mirror the prompt and are never shortened to fit. One that seems to go on past what could be read ends in "…". A tap only counts while the screen still shows that answer to that prompt. When the options can't be read, as when the agent folds them to fit, there are no numbered answers, never bare numbers: the extra keys, the keyboard and the composer remain. Each answer has a blocked-color outline, and the prompt's highlighted option gets a heavier outline and a ❯ marker. An answer that grants a standing permission ("Yes, and don't ask again", "Always allow") is quieter, with a neutral outline and regular-weight secondary text, and still sends on one tap. The composer's answer chips follow the same rule. The controls have a minimum visual height of 44 dp and touch targets of at least 48 dp. They stack one per row when they cannot each fit at 84 dp wide. The key strip groups terminal keys, paste, input mode, and the keyboard and composer actions; images attach from the composer. The input mode key, Cmd or Prose, changes the keyboard's layout for that pane only, until the app restarts, and is never saved; its tooltip and the line shown on switching say so. Settings chooses how panes start: Automatic, the default, gives a pane with an agent Prose and any other pane, shells and programs like vim alike, Command, and follows an agent that starts or ends in the open pane; Always Command and Always Prose ignore what runs there. A mode chosen with the key wins over both. While a pane's kind isn't known yet the last known kind holds, and a change waits until no word is being composed and the keyboard has been quiet for 2 s, so it never resends or drops what the keyboard was sending. A key typed just as the keyboard restarts, about 2 s after the previous one, can still be lost. Esc, tab, the four arrows and Enter are always visible without scrolling down to 360 dp, beside the pinned keyboard and composer keys. Below 432 dp, those nine keys share the bar's width at 40 to 48 dp each, with a 48 dp height. This deliberately departs from the 48 × 48 dp target guideline, in width only. Their glyph labels follow the font scale while they fit and otherwise keep their unscaled size. The remaining keys scroll, starting with ^C and paste. A key acts when the finger lifts, so a scroll that starts on it sends nothing, and a tap that slips slightly over its edge still sends that key only. Held arrows and page keys repeat. While watching, the keys that write to the pane are dimmed, disabled and silent, and the row still scrolls. Watch-only states explain who has control and expose `Take control` when available. [`TerminalScreen.kt`](app/src/main/java/dev/herdroid/ui/terminal/TerminalScreen.kt) · [`ExtraKeysBar.kt`](app/src/main/java/dev/herdroid/ui/terminal/ExtraKeysBar.kt)

**Connection banner.** A full-width strip pairs an icon, a short status title, details, and contextual actions. Connecting shows progress. Offline retry includes a countdown and `Retry now`. Failures offer `Retry` and, for conditions the host editor can address, `Edit machine`. A connection ended elsewhere, such as from its notification, reads `Disconnected` and offers `Connect`. [`ConnectionBanner.kt`](app/src/main/java/dev/herdroid/ui/components/ConnectionBanner.kt) · [`SessionScreen.kt`](app/src/main/java/dev/herdroid/ui/session/SessionScreen.kt)

**Host key dialog.** A first key asks `Trust this machine?`, with `Trust & connect` as the filled button. A changed key uses the error-colored warning icon, shows both fingerprints, and makes `Cancel` the filled button. `Trust new key` is an error-colored text button. Back and outside taps refuse the key. [`PromptDialogs.kt`](app/src/main/java/dev/herdroid/ui/components/PromptDialogs.kt)

**Settings.** One column of readable width, under the headings Terminal, Agent status, Help, Updates and About. The rows of each section share one rounded surface, as in the other grouped lists. The terminal input mode is three radio rows, Automatic, Always Command and Always Prose, one per row so each label stays on one line at 200% on a 360 dp phone. Agent status holds the distinct status symbols and the notifications. Updates appears only in builds that update themselves. Help has the offline `How it works` screen and the demo machine. Privacy opens directly, and `Licenses` lists the app's license and every third-party notice. [`SettingsScreen.kt`](app/src/main/java/dev/herdroid/ui/SettingsScreen.kt) · [`HelpScreen.kt`](app/src/main/java/dev/herdroid/ui/HelpScreen.kt)

## Do's and Don'ts

### Do

- **Do** keep the server’s order and use the 2 dp neutral rail for focus.
- **Do** pair agent state color with a label or state semantics.
- **Do** share rounding across a row group and let rows grow from their 64 dp minimum for large text.
- **Do** match pane geometry to the server’s layout and identify the active pane with its neutral outline.

### Don't

- **Don't** use agent state colors for machine connection health or neutral selection.
- **Don't** apply solid attention fills to working, idle, or unknown statuses.
- **Don't** hard-code one app palette onto the terminal’s ANSI cells.
