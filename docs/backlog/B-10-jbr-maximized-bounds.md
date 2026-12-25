---
id: B-10
title: "JetBrains Runtime on a scaled Windows display: a maximized AppFrame window is larger than the screen"
status: done
priority: P1
size: S
stage: stage-native-behaviour
---

# B-10 — JetBrains Runtime on a scaled Windows display: a maximized AppFrame window is larger than the screen

On the JetBrains Runtime 25 (`jbrsdk-25.0.4.1-b635.79`) at 200 %, maximizing an `AppFrame` window
puts it over the taskbar and past the edges of the screen: what `youndie/appframe#60` fixed, on
another runtime. Seen 2026-12-25 while checking [B-02](B-02-windows-snap.md), on Windows 11 25H2,
one monitor 2560×1600, work area 2560×1520, by a click on the maximize button and `GetWindowRect`:

| Runtime | `main` at `5e2bbb0` | with B-02 |
|---|---|---|
| Temurin 21.0.11 | `2560×1520`, right | `2560×1520`, right |
| JetBrains Runtime 25.0.4.1 | `5120×3040` | `2590×1630` |

`5120×3040` is the work area times the scale once more. **Hypothesis:** the JetBrains Runtime scales
`Frame.maximizedBounds` itself, and `keepMaximizedBoundsOnWorkArea` hands it bounds another JDK
expects as they are. Not checked: other scales, a JetBrains Runtime 21, the runtime's source.

- **A route to try.** `SystemFrame` already stands in front of the window procedure: answering
  `WM_GETMINMAXINFO` there with the monitor's work area, in physical pixels, would leave no JDK
  anything to scale. `WorkArea.kt` would stay for where `SystemFrame` is not.
- Not this item: a second monitor ([B-05](B-05-multi-monitor-on-windows.md)), though the same route
  may answer it.

- AC: on Temurin and on the JetBrains Runtime, at 100 % and at a scale above it, a window maximized
  by the button, a double click, Win+Up and a drag to the top edge has exactly the work area's bounds.
- Anchors: `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/WorkArea.kt`,
  `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/SystemFrame.kt`.

## Findings

2026-12-25, the same machine. **The hypothesis holds**, and it is the runtime, not appframe: a bare
undecorated `java.awt.Frame` with `maximizedBounds` of `1280×760`, maximized at 200 %, comes out at
`2560×1520` (in AWT's units) on the JetBrains Runtime 21.0.10 and 25.0.4.1, and at `1280×760` on
Temurin 21.0.11 and Microsoft 25.0.3. In the runtime's source (`JetBrainsRuntime`, branch `jbr25`)
`WFramePeer.adjustMaximizedBounds` converts the bounds to physical pixels, as OpenJDK's does, and
`AwtFrame::_SetMaximizedBounds` in `awt_Frame.cpp` scales them up once more; OpenJDK's does not.

The route above was taken: `SystemFrame` answers `WM_GETMINMAXINFO` with the monitor's work area,
for a window with `resizable = false` too (research D6). `GetWindowRect` after each way to maximize,
the work area being `2560×1520`:

| | JetBrains Runtime 25, before | JetBrains Runtime 25 | Temurin 21 |
|---|---|---|---|
| The button, a double click, Win+Up, a drag to the top edge, launched maximized | `2590×1630` each | `2560×1520` each | `2560×1520` each |

- The same five, all `2560×1520`, at 100 % and 150 % on both runtimes. The scale there was
  `-Dsun.java2d.uiScale`; the display itself stayed at 200 %.
- JetBrains Runtime 21 at 200 %: all five right.
- `resizable = false` on the JetBrains Runtime 25: `5120×3040` before, `2560×1520` now, by the
  button, a double click and launched maximized. Win+Up does nothing to it, before and after.
- Restoring gives back the size and place from before; fullscreen there and back is unchanged.
- Held by `SystemFrameTest`, `a maximized window keeps to the work area whatever AWT makes of its
  bounds`: it hands AWT bounds twice too large, so it catches this on any JDK. With the answer taken
  out it fails with `1295×815` against `1280×760`.

Not checked: a second monitor ([B-05](B-05-multi-monitor-on-windows.md)), a taskbar that hides
itself, a display really set to another scale.
