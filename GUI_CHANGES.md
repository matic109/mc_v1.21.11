# GUI appearance update

The GUI uses a white loop emblem on a transparent background. The
editable artwork is `tools/branding/client-logo.svg`; run
`python tools/branding/render_logo.py` with Pillow to regenerate its GUI texture.

The world is dimmed without blur, and the
dark menu shell and opaque sidebar use their original colors and opacity.

The MODULES and GENERAL labels have a larger text scale, stronger contrast and
additional clearance above their first tab. Both labels fit within the sidebar.

The logo uses `logo_mark.png` with its sampling metadata. Module implementations,
configuration keys and input behavior are unchanged.

The menu keeps its original **390 × 248 logical size**, module catalog, module
names, category labels, Combat filter tabs, keybinds, and profile format. Its
surfaces, spacing, borders, switches and typography follow the supplied reference.

The result is not a pixel-identical copy: the original window dimensions,
Matictf branding, module ordering, category labels and additional Combat filter
strip are retained. The reference uses different content and window proportions.
Inter SemiBold is a close typography match; the reference's original font file
was not supplied.

| Files | Change |
| --- | --- |
| `src/main/java/dev/mccheat/ModScreen.java` | Neutral dark surfaces, narrower sidebar, separate header, compact cards, restrained orange accents, physical-pixel borders, reference-style switches and info buttons, aligned control hitboxes. |
| `src/main/java/dev/mccheat/mixin/TextRendererAccessor.java` | Exposes the existing glyph provider so text fields measure and draw the same GUI font. Owns no textures or native resources. |
| `src/main/resources/anticheat_test.mixins.json` | Registers the GUI font accessor. Existing mixins are retained. |
| `src/main/resources/assets/mccheat/font/` | Adds `gui.json`, `gui_input.json`, the static `inter-semibold.ttf` font and its `ofl.txt` license. The font is scoped to the menu. |
| `src/main/resources/assets/mccheat/textures/gui/icon_*.png.mcmeta` | Disables blur for Combat, Visuals, Misc, Settings, Configs, Theme, DonutSMP and Blatant tab artwork. All 16 original icon PNG files are unchanged. |
| `tools/gui-preview/` | Adds a separate development entrypoint and Gradle init script for real Minecraft screenshots and interaction checks. Excluded from the installed JAR. |
| `gui_preview.png` | Real Minecraft framebuffer screenshot at 1920 × 1080 using an offline demo profile, with no embedded image metadata. |

The spacing follow-up brings sidebar labels closer to their icons and centres
both within each tab. Search placeholder text and typed input share an inset and
vertical centre; the shortcut text is centred inside its keycap. The logo emblem,
brand name and version are aligned within the existing brand block.

Sidebar selection boxes now keep an equal inset from both panel edges. Expanded
settings include clearance below the header divider, around switches and slider
thumbs, and around the Reset footer. The footer has its own vertical gap, and its
click target follows the inset button. Expanded cards grow to fit that padding;
the overall menu dimensions remain 390 × 248.

`ModuleCatalog.java`, `ModConfig.java`, the client entrypoint, module implementation
files, mod metadata, Minecraft version, loader version and build dependencies are
unchanged. Source hashes were compared against the pre-change baseline.

Build the distributable with:

```powershell
.\gradlew.bat build
```

The distributable is `build/libs/matictf_client.jar`. Install it in the Minecraft
instance's `mods` folder. Build outputs, runtime configuration, worlds and local
verification reports are excluded by `.gitignore`.

See `tools/gui-preview/README.md` for the real-client preview command. Captures and
interaction reports are stored in `build/visual-check/iteration-*/`. These checks
exercise GUI behavior; they do not claim to validate every module's gameplay
behavior on external servers.

The preview uses an offline demo profile named `Player` and an isolated world
under `build/`. Its **32 checks** cover
toggles, sliders, choices, module and GUI keybinds, every
sidebar page, Combat filters, search, text editing, scrolling, config operations,
reopen state, GUI scales 2 and 3, resource reload and the inset Reset button.
`result.txt` records the overall result; `interaction-checks.txt` lists each check.
`final.png` is captured from the real 1920 × 1080 framebuffer without editing or
compositing. `section-clearance.png` also captures the purple theme with sliders
at their maximum values.
