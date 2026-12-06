# Actual Minecraft GUI preview

Run from the project root with Java 21:

```powershell
.\gradlew.bat --init-script tools/gui-preview/init.gradle runGuiPreview -PpreviewIteration=01
```

The development entrypoint opens the real `ModScreen` in Minecraft 1.21.11,
creates a disposable superflat world, exercises the existing controls, and captures
the framebuffer at 1920 × 1080. It closes the client after verification.
The offline demo profile is named `Player`; no personal Minecraft account is used.

Screenshots and the interaction report are written to
`build/visual-check/iteration-01/`. Use another iteration number after making a
visual correction. The world, options and config are isolated in
`build/gui-preview/run/`; the installed Minecraft instance is not used.

The init script creates a separate source set and a development-only Fabric mod.
A normal `gradlew.bat build` does not compile or package the preview entrypoint.

The GUI keeps its original 390 × 248 logical dimensions. The extra Combat filter
tabs and original category labels remain available. Original tab PNGs are reused
without alteration, with nearest-neighbor sampling; at GUI scale 3 their 32 × 32
source pixels map directly to the framebuffer. Other GUI scales follow Minecraft's
normal scaling.

The menu uses its original dark background and opaque sidebar, with no world
blur. The run exercises close/reopen, GUI scaling and resource reload.
`world-only.png` captures the world with the menu closed; `final.png` is the
unedited full GUI framebuffer.

The GUI uses Inter SemiBold (weight 600, optical size 18), bundled under the SIL Open
Font License in `src/main/resources/assets/mccheat/font/ofl.txt`. Minecraft manages
the font resources, including resource reloads. The font is scoped to this screen.
