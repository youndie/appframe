---
id: B-11
title: "Temurin 21 on a scaled Windows display: leaving fullscreen brings the window back at half its size"
status: done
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

## Findings

2026-12-25, the same machine. **AWT restores the bounds, and restores them wrong**; Compose and Skiko
only call it: `WindowPlacement` → Skiko's `PlatformOperations.setFullscreen` →
`GraphicsDevice.setFullScreenWindow`. A bare undecorated `java.awt.Frame` does the same on Temurin
21.0.11 and Microsoft 25.0.3, and not on the JetBrains Runtime 21 and 25, nor on Temurin with
`-Dsun.java2d.d3d=false`. So it is not Temurin's or 21's: it is every JDK whose AWT goes through
Direct3D's exclusive fullscreen, which is also where the `0x16000000` style comes from.

How it goes wrong, by OpenJDK 21's source and a trace of `Win32GraphicsDevice.getNativeScaleX`:

1. leaving Direct3D's fullscreen sends `WM_DISPLAYCHANGE`, and AWT builds its native screens anew,
   each with a scale of 1 (`Devices::UpdateInstance`);
2. the real scale is read by `Win32GraphicsEnvironment.displayChanged` on the event thread, which is
   still inside `setFullScreenWindow`;
3. that call goes on to `setBounds` with the bounds from before, and they reach Windows unscaled. The
   trace has a native scale of 1.0 there and 2.0 at the next event; `Window.bounds` is right
   throughout, so nothing in AWT sees a reason to move the window again.

`SystemFrame` now places the window by those bounds once AWT reports the move (research D7). With the
sample, `GetWindowRect` before and after a round trip:

| | Before | Now |
|---|---|---|
| Temurin 21, 200 %, floating 1400×900 | `700×450` | `1400×900` |
| Temurin 21, 200 %, snapped to the left half, 1280×1520 | `640×760` | `1280×1520` |
| Temurin 21, 150 %, floating 1400×900 | `933×600` | `1399×900` |

- The missing pixel at 150 % is AWT's: 1400 is not a whole number of its units there, and the
  JetBrains Runtime, which has no such bug, gives the same `1399×900` without this change.
- Microsoft 25 at 200 %: ten round trips, floating and snapped by turns, all back at their size;
  Temurin 21, six. `resizable = false` and the transparent macOS style come back too, and so does a
  window at 100 % and on the JetBrains Runtime 25, as before. Snapping works after it.
- **The wrong size is still seen for a moment**, until the event thread is done with the change of
  mode: mostly under 0.2 s, about a second in the slowest round trip.
- Held by `SystemFrameTest`, `a window leaves fullscreen for the place it had`, which takes the screen
  for a second. It can only fail on a display scaled above 100 %, so not on CI's Windows runner if
  that one is at 100 %; `physical bounds are scaled from the corner of the window's own screen` holds
  the arithmetic everywhere.

Not checked: a second monitor; a caller that goes from fullscreen straight to
`WindowPlacement.Maximized`, which this leaves alone. Not reported to OpenJDK: that is the owner's
to send.
