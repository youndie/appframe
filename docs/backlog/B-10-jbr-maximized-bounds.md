---
id: B-10
title: "JetBrains Runtime on a scaled Windows display: a maximized AppFrame window is larger than the screen"
status: open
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
