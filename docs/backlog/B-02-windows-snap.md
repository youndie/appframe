---
id: B-02
title: "Windows 11: make Snap Layouts and Aero Snap work on an AppFrame window, starting from what a real desktop shows"
status: done
priority: P1
size: L
stage: stage-native-behaviour
---

# B-02 — Windows 11: make Snap Layouts and Aero Snap work on an AppFrame window, starting from what a real desktop shows

**Hypothesis, not observed.** A Windows 11 user's first gestures with any window are hovering the
maximize button for the Snap Layouts flyout and dragging the window to a screen edge to snap it.
Reading the code says an `AppFrame` window gets neither:

- the maximize button is a Compose `clickable` (`appframe/src/desktopMain/kotlin/io/github/youndie/appframe/WindowControls.kt:58-116`),
  and nothing in `appframe/src` answers `WM_NCHITTEST`. Microsoft's guide for custom title bars
  ("Support snap layouts for desktop apps on Windows 11", learn.microsoft.com, read 2026-11-09) asks
  a Win32 app to return `HTMAXBUTTON` for the maximize button for the flyout to appear;
- the window is moved by appframe itself, `setLocation` per pointer event
  (`appframe/src/desktopMain/kotlin/io/github/youndie/appframe/TitleBarDrag.kt:72-96`, chosen in
  `youndie/appframe#61`), not by the system's move loop, which is where edge snapping lives.

Research [§1.3, Consequence 4, H1](../research/research-architecture.md).

## Where this runs

**In a native Windows 11 session, on the logged-in desktop** (the owner starts it there,
2026-12-25). Not in WSL: a WSLg window is a Linux window, and `HostOs` says so. Not over SSH: such a
session has no desktop to show the window on. The gestures move the real pointer, so nobody uses the
machine while they run.

`gradlew.bat :app:run` starts the demo; `gradlew.bat build` is the gate. Gradle needs a JDK 25
toolchain. `make fix` and `make check` need `make` and `python3`; where Windows has neither, run them
from WSL over the same checkout.

## Step 1 — the answer

Write down the Windows build (`winver`), the resolution and the scaling. Then, on the demo's window
and, **as the control, on an ordinary window such as Notepad in the same run**, with the same means
of sending the gesture:

| Gesture | Notepad (control) | AppFrame before | AppFrame after |
|---|---|---|---|
| Hover the maximize button: the Snap Layouts flyout | | | |
| Drag by the bar to the left edge | | | |
| Drag by the bar to the right edge | | | |
| Drag by the bar to the top edge | | | |
| Win+Left | | | |
| Win+Right | | | |
| Win+Up | | | |

- An agent may send the gestures itself (`SendInput`, `java.awt.Robot`) and read the result:
  `GetWindowRect` and `IsZoomed` against the work area, a screenshot for the flyout. If the control
  does not snap, the gesture was not delivered and the row says nothing about appframe. A cell
  nobody observed stays empty.
- Win+arrow is in the list because it does not depend on the bar: it separates "snapping is off for
  this window" from "our drag bypasses it". Read the window's style at the same time
  (`GetWindowLongPtr`, `GWL_STYLE`: `WS_THICKFRAME`, `WS_MAXIMIZEBOX`, `WS_CAPTION`) — an undecorated
  AWT frame may lack the ones snapping needs, and then a hit test alone will not bring it back.

## Step 2 — make it work, or write down why not

The route to try first: a window procedure that answers `WM_NCHITTEST` with `HTCAPTION` for the free
part of the bar and `HTMAXBUTTON` for the maximize button, so that the system does both the move and
the flyout. Nucleus does this for its own windows (NucleusFramework/Nucleus, MIT,
`window-runtime/src/main/native/windows/nucleus_tao_windows_deco.c`, read 2026-12-25); its window is
not an AWT one, so it shows the messages involved rather than code to take.

Not verified, to be settled on the way:

- Compose draws in a child component of the frame, and the hit test may reach the child's window
  before the frame's; then the child has to pass it on.
- Once the button is non-client, Compose no longer sees its hover, press and release, and they have
  to be handed back, or the button stops lighting up and clicking.
- Menus, `actions` and the other controls in the bar must keep their presses; only the free part of
  the bar is a caption.
- Turning on `WS_THICKFRAME` can bring back a system border and change how a maximized window meets
  the work area, which `WorkArea.kt` handles today.

**The price is a decision, and it is the owner's.** The library has no native dependency today, and
its floor is Java 21, where the foreign function API is still a preview. That leaves JNA as a new
dependency for every consumer, or a small DLL of our own per architecture. If step 1 confirms the
"no", bring a working prototype and its cost to the owner as a `question` before adding either.
Rejected as the only route: the JetBrains Runtime's custom title bar API, which would leave out every
app on another JDK. A refusal is a valid outcome if its reason is written.

- Not this item: more than one monitor and the edge scrollbar ([B-07](B-07-windows-hand-check.md),
  [B-05](B-05-multi-monitor-on-windows.md)); macOS window tiling; Linux edge tiling
  ([B-03](B-03-linux-wayland-gnome.md)).

- AC: the table above is filled in under Findings with the Windows version and scaling; for every
  "no" of an `AppFrame` window whose control says "yes", either a merged change after which the same
  gesture works, or a written refusal with its reason; the README says which. The behaviours of
  `youndie/appframe#60` and `youndie/appframe#61` still hold after the change: a double click
  maximizes and restores, a maximized window leaves the taskbar visible, dragging a maximized window
  restores it under the pointer, and a click with a pixel of jitter does not move it.
- Anchors: `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/TitleBarDrag.kt`,
  `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/WindowControls.kt`,
  `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/WorkArea.kt`,
  `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/AppFrame.kt`.

## Findings

2026-11-09, at `4a0fc01`: no `WM_NCHITTEST`, `HTMAXBUTTON`, `HTCAPTION`, window-procedure hook or
JNA dependency anywhere in `appframe/src`, `appframe/build.gradle.kts` or the version catalog — the
reading the hypothesis rests on still holds. Nothing beyond that was checked: the item's first step
is a person at a Windows 11 desktop, and the agent loop working this backlog has no interactive
Windows session. It did not try the gestures and does not record a result for any of them.

2026-12-25, at `5701894`: the reading was repeated and still holds. Compose is now 1.13.0; the
bytecode the research cites is 1.12.1's.

### The table

2026-12-25. Windows 11 Pro 25H2, build 26200.10251; one monitor, 2560×1600 at 200 %, the taskbar at
the bottom (work area 2560×1520). Gestures sent with `SendInput`, results read with `GetWindowRect`
and `IsZoomed`, the flyout from a screenshot; the demo ran on Microsoft's JDK 25. The control is a plain WinForms window
(`WS_OVERLAPPEDWINDOW`, `DefWindowProc`) rather than Notepad, which was open with somebody's unsaved
text. "Before" is `5e2bbb0`.

| Gesture | Control | AppFrame before | AppFrame after |
|---|---|---|---|
| Hover the maximize button: the Snap Layouts flyout | yes | no | yes |
| Drag by the bar to the left edge | snaps | no: left half off the screen | snaps, `0,0–1280,1520` |
| Drag by the bar to the right edge | snaps | no: half off the screen | snaps, `1280,0–2560,1520` |
| Drag by the bar to the top edge | maximizes | no | maximizes, taskbar visible |
| Win+Left | snaps | no | snaps |
| Win+Right | snaps | no | snaps |
| Win+Up | maximizes | maximizes | maximizes |

The style before was `0x960b0000`: `WS_MAXIMIZEBOX` but no `WS_THICKFRAME` and no `WS_CAPTION`.
`WS_THICKFRAME` alone brings Win+arrow back; `WS_CAPTION` is not needed.

### What was built

- `WS_THICKFRAME` with `WM_NCCALCSIZE` answered 0, so no system border shows and the content keeps
  its size; resizing stays Compose's strip. The window looks as it did: square corners, no border.
- The system's move loop, entered once the 4 px threshold is passed, instead of `HTCAPTION` over the
  free part of the bar. Menus, `actions` and the double click needed no change.
- `HTMAXBUTTON` over the maximize button, `HTTRANSPARENT` from Compose's canvas in front of it, and
  the button's hover, press and release handed back to the canvas.
- **No native dependency.** "That leaves JNA or a small DLL" above was wrong: the JDK's foreign
  function API works from Kotlin on Java 21 without `--enable-preview`. The decision and its price
  are [D5](../research/research-architecture.md).

### Checked after the change, on the same desktop

- #60 and #61: a double click maximizes and restores (24 of 24); a maximized window leaves the
  taskbar visible; dragging a maximized window restores it under the pointer (at 0.624 of the width,
  taken at 0.620); 2 px of jitter moves nothing.
- The button lights up on hover, also under the flyout, goes out on leaving, clicks, and does nothing
  when the press is released elsewhere. The top 8 dp above it still resize the window.
- Edges and a corner resize; a snapped window dragged off gets its size back; a floating window
  follows the pointer to the pixel; a press on a menu does not drag; minimize and back; fullscreen
  and back (on the JetBrains Runtime; see below), and snapping after it.
- `resizable = false` moves and does not snap. A transparent window (the macOS style) snaps.
- Java 21 (Temurin) and 25 (Microsoft, JetBrains Runtime), and the ProGuard output of
  `:app:proguardReleaseJars` on Java 21.

Two defects turned up on other runtimes. Both are on `main` as well, and are items of their own:

- on the JetBrains Runtime at 200 % a maximized window is larger than the screen —
  [B-10](B-10-jbr-maximized-bounds.md);
- on Temurin 21 at 200 % a window leaves fullscreen at half its size —
  [B-11](B-11-fullscreen-restores-half-size.md).

**Not checked:** more than one monitor and mixed scaling ([B-05](B-05-multi-monitor-on-windows.md)),
a taskbar that hides itself, touch and pen, Windows 10, Windows on ARM.

## Answered

- 2026-11-09, the owner: the Windows test is an item of its own —
  [B-07](B-07-windows-hand-check.md), which blocked this one.
- 2026-12-25, the owner: this item is run from Windows. The snapping check moved here from B-07, and
  B-07 no longer blocks it.
