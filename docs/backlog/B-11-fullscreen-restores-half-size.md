---
id: B-11
title: "Temurin 21 on a scaled Windows display: leaving fullscreen brings the window back at half its size"
status: open
priority: P2
size: S
stage: stage-native-behaviour
---

# B-11 — Temurin 21 on a scaled Windows display: leaving fullscreen brings the window back at half its size

With `MaximizeAction.Fullscreen` on Temurin 21.0.11 at 200 %, a window at `600,300`, 1400×900 physical
pixels, goes fullscreen and comes back at `300,150`, 700×450: its bounds divided by the scale. On the
JetBrains Runtime 25 it comes back as it was. Seen 2026-12-25 while checking
[B-02](B-02-windows-snap.md) (Windows 11 25H2, `GetWindowRect`), and the same on `main` at `5e2bbb0`,
so it is not B-02's doing.

The two runtimes take different routes: in fullscreen the window's style is `0x16000000` on Temurin
and unchanged on the JetBrains Runtime. Which code restores the bounds — Compose's, Skiko's or AWT's —
was not looked at, nor were other scales or Temurin 25.

- AC: the code that restores the bounds is named here; then either a change after which the window
  comes back at its own bounds on Temurin 21 at 200 %, or a report upstream linked from here and a line
  in the README.
- Anchors: `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/WindowActions.kt`,
  `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/Fullscreen.kt`.
