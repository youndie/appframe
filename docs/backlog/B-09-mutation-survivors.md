---
id: B-09
title: "What kaputt's mutants say about the two Windows title-bar fixes"
status: open
priority: P3
size: S
stage: stage-native-behaviour
---

# B-09 — What kaputt's mutants say about the two Windows title-bar fixes

`appframe` mutates through sborka's `io.github.youndie.sborka.mutation` convention (kaputt, youndie/kaputt#5). The
repository has two `fix:` commits, #60 (`8390f4b`, maximize on a double click and keep off the taskbar) and #61
(`5ab52f9`, restore a maximized window when its bar is dragged); both were replayed on `desktop` on 2026-12-22:

```bash
./gradlew --no-configuration-cache :appframe:mutationTest -Pmutation.targets=desktop -Pmutation.since=8390f4b~1 \
  "-Pmutation.target=*AppFrame.kt,*TitleBar.kt,*TitleBarDrag.kt,*WorkArea.kt"
```

62 mutants on lines changed since `8390f4b~1`: 31 killed, 31 survived (27 never executed), in 26 s on an M1 (the
instrumented baseline: 1.7 s). On the fixes' own lines: #61 44 mutants, 20 killed, 24 survived; #60 17, 10 killed, 7
survived. The pure parts — `Grab`, `workAreaOf`, `needsWorkAreaBounds` — are held; what survives is the code that
needs a window.

## Holes — a behaviour no test pins

1. **The drag loop** (`TitleBarDrag.kt:73–98`, `dragWindow`, 19 mutants, never executed): a press that ends without a
   move, the threshold gating the first move, the restore of a maximized window on that first move and not before, a
   pointer the screen cannot report. The tests reach `Grab` only. The loop needs an AWT window, so a test of it needs a
   display or a seam that hands it a fake `Window` and fake pointer positions; until then B-07's hand check is what
   holds it.
2. **A window of zero width** (`TitleBarDrag.kt:127`, `window.width > 0` and its `0.0`, 5 mutants, the `0.0` pair never
   executed): no test takes hold of a window that has no width yet, where `>=` divides by zero.
3. **Keeping the maximized bounds on the work area** (`WorkArea.kt:43–58`, 6 mutants, never executed): the listener
   that refreshes `maximizedBounds` on every move — set at once, refreshed, removed by the returned handle — is never
   run; the tests check `workAreaOf` and `needsWorkAreaBounds` only. Like hole 1 it needs a `Frame`.
4. **A taskbar on the right** (`WorkArea.kt:30`, `- insets.right` → `+`): both tests have `right = 0`.

## Done when

Holes 1–4 each have a test that kills their mutants (rerun the command above), or the behaviour is declared here as
held by B-07's hand check, with the reason.
