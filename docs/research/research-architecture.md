---
id: research-architecture
title: appframe — what the library is, and what has been checked on which desktop
type: research
status: active
date: 2026-11-09
---

# Research: appframe

appframe is a window frame for Compose Multiplatform desktop applications: `AppFrame` opens an
undecorated `Window` and draws the title bar in Compose — platform-shaped controls, Material menus
inside the bar, rounded corners on macOS — so that the frame follows the app's theme instead of the
operating system's. It is a drop-in replacement for a `Window { … }` block. Everything a native frame
gives a window for free (moving, resizing, snapping, maximizing to the work area) has to be rebuilt
or handed back to the system, and that is where the open questions of this document are.

This document records what was read in the code and in the published artefacts, which behaviours
were checked by hand on which desktop and in which pull request, and what is still a hypothesis,
with the backlog item that answers it. It is amended, not rewritten.

---

## 1. Verified facts

### 1.1 Modules, target, coordinates

Read at `youndie/appframe@3aa929298f25867c71e727f3d1708ed209fe8725`.

| Fact | Where verified |
|---|---|
| Two modules: `:appframe` (the library) and `:app` (the demo, published nowhere) | `settings.gradle.kts`, `app/build.gradle.kts` |
| One Kotlin target, `jvm("desktop")`; the library exposes Compose `runtime`, `foundation`, `ui`, `material3` and `desktop.common` as `api` | `appframe/build.gradle.kts` |
| Published as `io.github.youndie:appframe` (KMP root) and `io.github.youndie:appframe-desktop`; 0.3.0 is the current release, the head is `0.3.1` | `gradle.properties`, `README.md` (Installation) |
| Bytecode floor Java 21 (`sborka.jvmFloor=21`); compiled against Compose Multiplatform 1.12.1 from the shared catalog | `gradle.properties`, `gradle/libs.versions.toml`, `youndie/appframe#62` (cites `ui-desktop-1.12.1.jar`) |
| CI builds and runs `check` on `ubuntu-latest`, `windows-latest` and `macos-latest`; `check` includes ktlint, unit tests and 18 viddik screenshot goldens of the title bar | `.github/workflows/build.yml`, `appframe/build.gradle.kts` (`viddik { verifyOnCheck = true }`) |
| Unit tests cover pure rules only — host detection, the GTK button layout parser, the fullscreen-fallback rule, the work-area rectangle, the drag threshold, menu shortcuts. No test opens a window and moves or resizes it | `appframe/src/desktopTest/kotlin/io/github/youndie/appframe/` |
| There is no CHANGELOG and no upgrade note in the repository; what changed in a release is written only in its GitHub release text | repository tree; `gh release view v0.3.0` |

**Consequence 1.** CI proves that the bar *draws* the same on all three runners. Nothing in CI
proves that a window *behaves*: every statement below about moving, resizing or snapping is either
a hand check with a pull request behind it, or a hypothesis.

### 1.2 What was checked by hand, where

| Behaviour | Desktop | Where recorded |
|---|---|---|
| Zoom button zooms; `MaximizeAction.Fullscreen` covers the screen through AWT fullscreen, three round trips each with `java.awt.Robot` | macOS | `youndie/appframe#30` |
| Double click on the bar maximizes and restores; a maximized window keeps to the work area (taskbar visible) | Windows 11, 150 %, **one monitor** | `youndie/appframe#60` |
| Dragging a maximized window restores it under the pointer; 2 px of jitter does not move it | Windows 11, 150 %, **one monitor** | `youndie/appframe#61` |
| An 8 dp scrollbar flush with the right edge cannot be dragged — the resize strip covers it | macOS | `youndie/appframe#62` |
| A thinner `resizeBorder` frees that scrollbar | — **not checked** | `youndie/appframe#63` ("Not checked by hand") |
| Snapping: drag to the left, right and top edge, Win+Left / Right / Up, the Snap Layouts flyout; an ordinary window as the control | Windows 11 25H2 (26200.10251), 200 %, **one monitor**; gestures sent with `SendInput` | [B-02](../backlog/B-02-windows-snap.md) |
| Anything on Linux beyond the screenshot goldens | — **not checked** | no pull request records one |
| More than one monitor | — **not checked** | `youndie/appframe#60`, `youndie/appframe#61` ("Not verified: multiple monitors") |

**Consequence 2.** The README's feature line "respects the taskbar/dock and multi-monitor setups"
(`README.md:24-25`) is ahead of the evidence on its second half: the multi-monitor path
(`WorkArea.kt`, refreshed on every move) is covered by a unit test of the rectangle only
(`WorkAreaTest.kt`). [B-05](../backlog/B-05-multi-monitor-on-windows.md) checks it.

### 1.3 How a window is moved and resized, per platform

| Fact | Where verified |
|---|---|
| On Windows, appframe decides when a press on the bar is a drag (a 4 px threshold) and then enters the system's move loop (B-02); it moves the window itself, `setLocation` from `MouseInfo`, only where it cannot: a window that is not resizable, a JVM without native access | `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/TitleBarDrag.kt`, `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/SystemFrame.kt` |
| Elsewhere it uses Compose's `WindowDraggableArea` | `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/TitleBarDrag.kt:33-37` |
| `WindowDraggableArea` hands the move to the window manager **only on the JetBrains Runtime**: it asks `JBR.isWindowMoveSupported()` and then uses `JbrMoveHandler` (`com.jetbrains.WindowMove.startMovingTogetherWithMouse`); on any other JDK it uses `StandardMoveHandler`, which calls `Window.setLocation` from `MouseInfo` | `foundation-desktop-1.12.1.jar!/androidx/compose/foundation/window/WindowDraggableArea_desktopKt.class`, `foundation-desktop-1.12.1.jar!/androidx/compose/foundation/window/JbrMoveHandler.class`, `foundation-desktop-1.12.1.jar!/androidx/compose/foundation/window/StandardMoveHandler.class` (read with `javap -c`) |
| The resize strip resizes by hand on every platform: `UndecoratedWindowResizer` reads `MouseInfo` and calls `Window.setSize` / `Window.setLocation` | `ui-desktop-1.12.1.jar!/androidx/compose/ui/window/UndecoratedWindowResizer.class` (read with `javap -c`) |
| The window controls are Compose `clickable` + `hoverable` boxes. On Windows the maximize button also answers the system's hit test with `HTMAXBUTTON`, and the non-client mouse messages that follow are handed back to Compose's canvas (B-02) | `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/WindowControls.kt`, `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/SystemFrame.kt` |
| AWT ignores the position a mouse message carries and reads `GetMessagePos()`, so a message handed on has to be sent from inside the one it stands for | `openjdk/jdk25u@d17dc611d056e915062e13404c1f6c7a15dfe6e7!/src/java.desktop/windows/native/libawt/windows/awt_Component.cpp` (`WindowProc`), and observed |

**Consequence 3.** The KDoc's "on Linux Compose hands the move to the window manager"
(`TitleBarDrag.kt:29-30`) is true on the JetBrains Runtime and false on Temurin or any other JDK,
which the README's "Java 21" requirement admits. The KDoc was corrected to say so in
B-03; Compose's hand-rolled move also starts on the first press and never restores a maximized
window (`StandardMoveHandler.onDrag`, read with `javap -c`). Whether the hand-rolled move and resize work on a
Wayland session is therefore two questions, one per runtime — [B-03](../backlog/B-03-linux-wayland-gnome.md).

**Consequence 4.** On Windows neither the move nor the maximize button goes through the system, and
Windows 11's Snap Layouts flyout and Aero Snap are system behaviours of exactly those two —
[B-02](../backlog/B-02-windows-snap.md). This was a reading of the code until 2026-12-25, when B-02
observed it — Win+arrow did not work either, for want of `WS_THICKFRAME` — and changed it (D5).

### 1.4 0.3.0 changed `AppFrame`'s signature, in source and in bytecode

| Fact | Where verified |
|---|---|
| 0.2.0: `resizable: Boolean` is followed by `alwaysOnTop: Boolean` | `youndie/appframe@v0.2.0!/appframe/src/desktopMain/kotlin/io/github/youndie/appframe/AppFrame.kt` |
| 0.3.0: `resizeBorder: Dp = 8.dp` sits between them | `appframe/src/desktopMain/kotlin/io/github/youndie/appframe/AppFrame.kt:95-97`, `youndie/appframe#63` |
| The JVM method changed name: 0.2.0 has `AppFrameKt.AppFrame(...)`, 0.3.0 has only `AppFrameKt.AppFrame-AlbwjTQ(...)` — `Dp` is a value class, so the name is mangled | `appframe-desktop-0.2.0.jar!/io/github/youndie/appframe/AppFrameKt.class`, `appframe-desktop-0.3.0.jar!/io/github/youndie/appframe/AppFrameKt.class` (read with `javap`) |
| The v0.3.0 release text calls the change "source-incompatible for positional callers"; it does not mention bytecode | GitHub release `v0.3.0` |

**Consequence 5.** 0.3.0 is binary-incompatible as well: a library compiled against 0.2.0 that calls
`AppFrame` fails with `NoSuchMethodError` when an application puts 0.3.0 on its classpath, even if
every argument is named. Recorded, with the positional call that stops compiling, in the 0.3.0 entry
of [`CHANGELOG.md`](../../CHANGELOG.md) — [B-01](../backlog/B-01-changelog-and-upgrade-notes.md).

---

## 2. Decisions

### D1. The default resize border stays Compose's 8 dp

`youndie/appframe#62` listed three options: a thinner strip, insetting the content, documenting the
8 dp. `youndie/appframe#63` took the parameter and kept the default, so that nothing changes for an
existing caller; the KDoc on `AppFrame` (`AppFrame.kt:80-85`) carries the workaround. Rejected:
insetting the content, which would move every existing layout by 8 dp. The price: a newcomer who
reads only the README does not learn about the strip — [B-04](../backlog/B-04-document-the-resize-border.md).

### D2. On macOS the green button zooms rather than going fullscreen

AppKit refuses `toggleFullScreen:` for a borderless window while `WindowState.placement` reports
`Fullscreen` anyway (`youndie/appframe#30`, measured bounds in the PR). `TitleBarStyle.MacOs` zooms;
`MaximizeAction.Fullscreen` uses AWT fullscreen, without a separate Space
(`appframe/src/desktopMain/kotlin/io/github/youndie/appframe/Fullscreen.kt`).

### D3. On Windows appframe drags the window itself

`WindowDraggableArea` moved a maximized window without restoring it and moved on a pixel of jitter
(`youndie/appframe#61`). The replacement waits for `SM_CXDRAG`'s default 4 px and restores before it
moves (`TitleBarDrag.kt`). Consequence 4 was the price; since D5 this is the fallback, and the
threshold is what remains of it on every resizable window.

### D4. A design that draws under the bar gets a slot, and the old signature stays (B-08)

`AppFrame(background = …)` is drawn under the frame's column, and the bar turns transparent while it
is set; `showTitle = false` draws no title and leaves the window's. Rejected: a bar colour alone,
which shows only what is behind the column — nothing the caller draws; content running under the
bar, which moves every existing layout or needs a flag and an inset; a field on `TitleBarStyle`, a
data class whose constructor and `copy` change descriptors with each field. Adding parameters
changes `AppFrame`'s JVM descriptor (§1.4), so 0.3.0's is kept as a `DeprecationLevel.HIDDEN`
overload that calls the new one: the price is a second `AppFrame` in the source, invisible to
callers. [B-08](../backlog/B-08-background-under-the-title-bar.md).

### D5. Snapping goes through the system, called with the JDK's own foreign function API (B-02)

The window gets `WS_THICKFRAME`, with the border it brings answered away in `WM_NCCALCSIZE`; a drag
is handed to the system's move loop once appframe has decided it is one; the maximize button answers
`HTMAXBUTTON`. Rejected: `HTCAPTION` for the free part of the bar, which would need every menu and
every `actions` slot measured out of it, where Compose already knows whose press it is.

The calls are made through `java.lang.foreign`. It is final from Java 22 and a preview in 21, the
floor; `javac` refuses a preview API without a flag, but Kotlin compiles against it and the JVM runs
it — tried on Temurin, Corretto and the JetBrains Runtime 21. Only functions that are the same in 21
and 22 are used. Rejected: JNA, a dependency for every consumer; a DLL of our own, one per
architecture to build and ship. The price: on Java 21 the library leans on an API that its JDK calls
a preview. 21 is a closed release line, so the API there does not move; if it fails to link anyway
the window falls back to D3 and does not snap.

`MethodHandle.invokeExact` is not to be used there: ProGuard, which Compose's release builds run,
reads its call sites as missing methods and fails the consumer's build (`:app:proguardReleaseJars`,
seen with ProGuard 7.8.0). CI does not run that task.

### D6. On Windows the window procedure says where a maximized window goes (B-10)

`Frame.maximizedBounds` is not enough: the JetBrains Runtime scales it twice — `WFramePeer` turns it
into physical pixels, as OpenJDK's does, and then its native `AwtFrame::_SetMaximizedBounds` scales
it up again. So `SystemFrame` answers `WM_GETMINMAXINFO` with the monitor's work area, which Windows
gives in physical pixels, and no JDK has anything to scale. Rejected: dividing the bounds by the
scale on that runtime, which breaks the day it is fixed there. `WorkArea.kt` stays for a window
without a `SystemFrame`.

### D7. After fullscreen the window is placed again, by the bounds AWT remembers (B-11)

`GraphicsDevice.setFullScreenWindow(null)` gives a window its bounds back while AWT's native side has
the display's scale at 1, wherever AWT draws through Direct3D. `SystemFrame` waits for AWT to report
the move, when the scale is known again, and places the window by AWT's bounds, which were right all
along. Rejected: correcting the size inside the window procedure, before it is seen, because AWT
would then read the right size at the wrong scale; `sun.java2d.d3d=false`, a switch for the whole
application that a library has no business setting; a fullscreen of our own, which
`WindowState.placement` would not report.

---

## 3. Hypotheses, each with the item that answers it

| # | Hypothesis | Answered by |
|---|---|---|
| H1 | On Windows 11, hovering the maximize button shows no Snap Layouts flyout, and dragging the window to a screen edge does not snap it — **confirmed 2026-12-25, then fixed (D5)** | [B-02](../backlog/B-02-windows-snap.md) |
| H2 | On a GNOME Wayland session (XWayland, the default AWT toolkit), move and resize work on the JetBrains Runtime; on Temurin, where both are `setLocation`/`setSize`, some of them do not | [B-03](../backlog/B-03-linux-wayland-gnome.md) |
| H3 | A maximized window on a second monitor keeps to that monitor's work area, as `WorkArea.kt` intends | [B-05](../backlog/B-05-multi-monitor-on-windows.md) |
| H4 | A `resizeBorder` thinner than the scrollbar frees its thumb, on macOS and Windows | [B-04](../backlog/B-04-document-the-resize-border.md) |

### Not checked, and deliberately without an item

macOS beyond D2 — whether the green button's hover menu of window tiles appears, whether a double
click on the bar follows the system's "double-click a window's title bar" setting (appframe always
toggles: `TitleBar.kt:181-207`). No issue, no consumer report and no hand check points at either;
an item is opened when one does.
