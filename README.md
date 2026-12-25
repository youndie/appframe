# AppFrame

[![kotlin](https://img.shields.io/badge/Kotlin-2.4.20-blue?logo=kotlin&logoColor=white)](https://kotlinlang.org)
![Static Badge](https://img.shields.io/badge/Desktop-blue)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.youndie/appframe?color=40c14a)](https://central.sonatype.com/artifact/io.github.youndie/appframe)
[![license](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)

A customizable window frame library for [Compose Multiplatform](https://www.jetbrains.com/compose-multiplatform/)
desktop applications. Provides a modern, native-looking window with a Compose-drawn title bar and
standard window controls.

![Screenshot](/Screenshot.png?raw=true "Example App Screenshot")

## Features

* **Platform-aware controls** — traffic lights on the left on macOS, minimize/maximize/close on the
  right on Windows, picked automatically from the host OS
* On Linux there is no single convention, so the desktop is asked directly: the GTK button layout
  (`org.gnome.desktop.wm.preferences button-layout`) decides both the side and which buttons exist —
  right on GNOME/KDE/XFCE (GNOME ships with Close only), left on elementary OS and the old Unity
  layout. Falls back to the right-hand layout if the setting can't be read.
* Windows 11 button metrics including the red close-button hover; macOS traffic lights dim when the
  window loses focus and reveal their glyphs on hover
* Correct maximize via `WindowPlacement.Maximized` — respects the taskbar/dock and multi-monitor
  setups; on macOS the green button zooms, and `MaximizeAction.Fullscreen` covers the whole screen
  even though AppKit will not give an undecorated window its native fullscreen ([Zoom and
  fullscreen](#zoom-and-fullscreen))
* Rounded window corners where the platform expects them (macOS), squared off automatically while
  maximized or fullscreen
* Double-click the title bar to toggle maximize
* Windows snapping, as on any other window: drag to a screen edge, Win+arrow, and the Snap Layouts
  flyout over the maximize button ([Snapping on Windows](#snapping-on-windows))
* Custom `actions` slot in the title bar
* Material menus **inside** the title bar — submenus, checkable items and shortcuts that work while
  the menu is closed, instead of a Swing `JMenuBar` strip that ignores your theme ([Menus](#menus))
* Fully theme-aware — Material 3 colors, works inside any `MaterialTheme`
* No icon dependencies — the glyphs are drawn with `Canvas`
* Drop-in replacement for your `Window` block

## Installation

The library is on Maven Central, so no extra repository is needed:

```kotlin
desktopMain.dependencies {
    implementation("io.github.youndie:appframe:0.3.1")
}
```

Gradle resolves `appframe` to its desktop variant through the module metadata, in a multiplatform
module and in a plain `kotlin("jvm")` one alike. A build that reads only the POM — Maven, for
one — takes the variant directly: `io.github.youndie:appframe-desktop:0.3.1`.

Requirements: **Java 21** (the published metadata says so, and Gradle refuses the dependency on an
older toolchain rather than failing at class loading) and **Compose Multiplatform 1.13**, which the
library is compiled against.

What changed in each release, and how to upgrade: [CHANGELOG.md](CHANGELOG.md). Moving from 0.2.0
to 0.3.0 breaks positional `AppFrame` calls in source, and anything compiled against 0.2.0 in
bytecode — read its **Upgrading** part before bumping a library built on appframe.

The `0.1.x` builds were published to `https://reposilite.kotlin.website/releases` as
`appframe-desktop` only; that repository can be dropped when moving to Maven Central.

Every push to `main` still goes there, as `<next release>.<run>` — `0.3.2.<run>` is a build on the
way to `0.3.2`, not a release. In Maven's ordering it sorts above `0.3.2` itself, so a build that
takes one is not offered the release as an upgrade: moving to Maven Central is a hand edit.
`0.2.0.28`–`0.2.0.30` are builds of `0.2.0` and the two commits after it, published before the
head moved; nothing needs them.

## Usage

```kotlin
fun main() = application {
    MaterialTheme {
        AppFrame(onCloseRequest = ::exitApplication, title = "My App") {
            App(modifier = Modifier.fillMaxSize())
        }
    }
}
```

### The resize strip at the edges

An `AppFrame` window is undecorated, so it has no system border to grab. To keep it resizable,
Compose lays a strip **8 dp** thick over every edge of the content, and a press on it resizes the
window. Whatever the content puts flush with an edge sits under that strip: a stock
`VerticalScrollbar` against the right edge — also 8 dp — is covered entirely, shows a resize
cursor, and its thumb cannot be dragged.

Keep such content 8 dp in from the edges, or set the strip's thickness with `resizeBorder`:

```kotlin
AppFrame(onCloseRequest = ::exitApplication, resizeBorder = 4.dp) { /* content */ }
```

`0.dp` removes the strip, and the window can then no longer be resized by its edges. The default
stays 8 dp so that nothing changes for an existing window. The sample's **View ▸ Edge scrollbar**
and **View ▸ Resize border** show the case.

### Snapping on Windows

An undecorated window normally loses Windows' snapping. `AppFrame` gives it back: dragging the bar to
an edge of the screen, Win+Left / Right / Up, and Windows 11's Snap Layouts over the maximize button
all work, on any JDK from 21 and with nothing to add to the build. A window with `resizable = false`
does not snap, as Windows itself has it.

It is done by calling `user32.dll` through the JDK's foreign function API, a *restricted* one: the
JVM may print a warning about native access, the same one Compose's own renderer prints on recent
JDKs. `--enable-native-access=ALL-UNNAMED` among the application's `jvmArgs` silences both. Where the
JVM will not make such calls the window still moves, resizes and maximizes, and does not snap.

A title bar in a hand-rolled `Window` — `TitleBar` without `AppFrame` — does not get this.

### Drawing under the title bar

By default the title bar is a strip of `MaterialTheme.colorScheme.surfaceVariant` and the content
starts below it. A design whose window background runs under the bar — a texture, a gradient, an
image — passes that background to `AppFrame` instead:

```kotlin
AppFrame(
    onCloseRequest = ::exitApplication,
    title = "My App",            // still the window's title: the Dock, the taskbar, the switcher
    showTitle = false,           // but not drawn in the bar
    background = { Stage(Modifier.matchParentSize()) },
    actions = { RecordButton() },
) {
    App(Modifier.weight(1f))     // draw nothing where the stage should show through
}
```

`background` is drawn under the whole frame, the bar included, and inside the window's rounded
corners; while it is set the bar draws no surface of its own. The window controls, the double click
and the drag by the bar and the resize strip work as before, and the bar keeps every press on it to
itself — none reaches the background. The bar's glyphs still take
`MaterialTheme.colorScheme.onSurfaceVariant`. `showTitle = false` works with or without a background.

The sample's **View ▸ Background under the title bar** and **View ▸ Title in the bar** show both.

### Choosing a layout explicitly

`AppFrame` uses `TitleBarStyle.forHost()` by default. Any of the built-in styles — or a `copy()` of
one — can be passed in, which is handy for demos and screenshots:

```kotlin
AppFrame(
    onCloseRequest = ::exitApplication,
    style = TitleBarStyle.Windows, // .MacOs, .Linux, or forHost(HostOs.Linux)
    actions = {
        IconButton(onClick = ::openSettings) { /* … */ }
    },
) { /* content */ }
```

Every visual aspect is a field on `TitleBarStyle`: bar height, which side the controls sit on, their
order, appearance (`Bars` or `TrafficLights`), button and glyph size, spacing, title alignment,
window corner radius, and whether the middle button maximizes or goes fullscreen.

One caveat when swapping styles at runtime: `cornerRadius > 0` makes `AppFrame` ask for a
transparent window, and transparency cannot change after a window is shown. Only the style used on
the first composition decides whether the window can be rounded; later styles animate the radius
inside that decision (and are ignored if the window started opaque).

The title bar can also be used on its own inside a hand-rolled `Window` via the `TitleBar`
composable, and `WindowState.toggleMaximized()` / `isMaximized` / `isFullscreen` are public helpers.
Provide `LocalAppFrameWindow` around it so its zoom button can reach the window.

### Menus

`menuBar` draws Material menus in the title bar, laid out after the app icon — the arrangement of
every single-row title bar with menus, from VS Code to a GNOME header bar:

```kotlin
AppFrame(
    onCloseRequest = ::exitApplication,
    menuBar = {
        Menu("File") {
            Item("New", shortcut = MenuShortcut.primary(Key.N)) { newDocument() }
            Menu("Open Recent") {
                recent.forEach { Item(it.name) { open(it) } }
            }
            Separator()
            Item("Save", shortcut = MenuShortcut.primary(Key.S), enabled = dirty) { save() }
        }
        Menu("View") {
            CheckboxItem("Word wrap", checked = wrap) { wrap = it }
            Separator()
            themes.forEach { RadioButtonItem(it, selected = it == theme) { theme = it } }
        }
    },
) { /* content */ }
```

The DSL mirrors Compose's own `MenuBar` — `Menu`, `Item`, `CheckboxItem`, `RadioButtonItem`,
`Separator`, and `Menu` again for a submenu. Sliding along the bar switches between open menus, and
hovering an item opens its submenu, the way a desktop menu bar behaves.

Menus also take over where the title goes: with a menu bar in the row the title is centered on the
space they leave over and drawn a step back, whatever `TitleBarStyle.titleAlignment` says. A
start-aligned title — the Windows layout — would otherwise sit right against the last menu in the
same size and weight, and read as one more menu.

Shortcuts are `MenuShortcut`, not Compose's `KeyShortcut`, which keeps its key and modifiers
internal — there would be no way to draw `⌘N` next to the item or to match a key event against it.
`MenuShortcut.primary(Key.N)` is Command on macOS and Ctrl everywhere else. They fire whether or not
their menu is open, including from inside a closed submenu, and a disabled item — or an item in a
disabled menu — does not fire at all.

The bar itself is `AppMenuBar`, public so it can go into a hand-rolled title bar too.

#### Still want the Swing menu bar?

Some apps want the real thing — on macOS, the system menu bar at the top of the screen. `AppFrame`'s
content is an `AppFrameScope`, which is both a `ColumnScope` and Compose's `FrameWindowScope`, so
`MenuBar { … }` works inside it as usual:

```kotlin
AppFrame(onCloseRequest = ::exitApplication) {
    MenuBar {
        Menu("File") { Item("New", onClick = ::newDocument) }
    }
    App(Modifier.weight(1f))
}
```

### Zoom and fullscreen

`TitleBarStyle.maximizeAction` decides what the middle button and a double click do:

| | `MaximizeAction.Maximize` | `MaximizeAction.Fullscreen` |
|---|---|---|
| Windows, Linux | `WindowPlacement.Maximized` | `WindowPlacement.Fullscreen` |
| macOS | `WindowPlacement.Maximized` | whole screen, via AWT — see below |

macOS is the awkward one. Its green button normally goes fullscreen, but that is a decorated
window's privilege: AppKit ignores `toggleFullScreen:` on the borderless window an undecorated
`AppFrame` is. Nothing throws, and `WindowState.placement` reports `Fullscreen` regardless, so a
title bar that trusts the placement redraws as if the window had resized — while the window sits
there at the same size. That is why `TitleBarStyle.MacOs` zooms instead: filling the work area is
what an option-click on the green button does, and it is real.

Asking for `MaximizeAction.Fullscreen` anyway still works — `AppFrame` hands the window to AWT's own
fullscreen, which covers the screen with the menu bar and Dock out of the way. There is no separate
Space and no slide animation; it is the only fullscreen a borderless window can have.

```kotlin
AppFrame(
    onCloseRequest = ::exitApplication,
    style = TitleBarStyle.MacOs.copy(maximizeAction = MaximizeAction.Fullscreen),
) { /* content */ }
```

## Screenshot tests

The title bar is covered by [viddik](https://github.com/youndie/viddik) screenshot tests — one
parameterized fixture in `appframe/src/desktopTest/.../TitleBarScreenshots.kt` produces a golden per
platform layout (Windows, Windows maximized, macOS focused/unfocused, GNOME, left-side Linux, and
Windows/macOS with menus), each in light and dark.

The wiring comes from viddik's Gradle plugin (`id("io.github.youndie.viddik")` in
`appframe/build.gradle.kts`), and verification is part of `check` — `./gradlew build` runs it:

```shell
./gradlew :appframe:viddikRecord                           # (re-)record, then look at the PNGs
./gradlew :appframe:viddikVerify                           # verify all 18
./gradlew :appframe:viddikVerify --component "Linux GNOME" # just one layout, light and dark
./gradlew :appframe:viddikShowroom                         # browse the fixtures in a window
```

**Goldens are recorded wherever you work, and committed.** The fixtures build their theme with
viddik's `viddikTypography()`, which draws in a bundled Roboto instead of whatever font the host
happens to have — so the capture no longer depends on the machine it runs on. Recorded on macOS and
on `ubuntu-latest` and compared byte for byte, all eighteen PNGs come out identical, which is why
CI verifies on all three runners rather than on the one that recorded them.

> This is what viddik's bundled font buys a project that has none of its own. A project that ships
> its own font should keep using it and run the bytes through `normalizeVerticalMetrics()` instead —
> substituting Roboto into a golden of a UI that doesn't use Roboto is worse than useless.

## Development

What was checked on which desktop, the open questions and the backlog: [`docs/`](docs/README.md),
[`backlog.md`](backlog.md).

A pull request that changes what a caller sees adds its line under `Unreleased` in
[CHANGELOG.md](CHANGELOG.md); the rule is at the top of that file.

Mutation testing (kaputt, through sborka's `io.github.youndie.sborka.mutation`) is wired on `appframe` and does nothing
until `mutationTest` is named:

```bash
./gradlew --no-configuration-cache :appframe:mutationTest -Pmutation.targets=desktop
```

It mutates the lines changed since `origin/main`; `-Pmutation.since=<rev>` moves the base and
`-Pmutation.target=<glob>,<glob>` narrows it to files. `@Composable` bodies are not mutated. What the first run found is
[B-09](docs/backlog/B-09-mutation-survivors.md).

## Running the sample

```shell
./gradlew :app:run
```

The sample switches between the platform layouts at runtime, and its **View** menu flips the zoom
button between maximizing and fullscreen.
