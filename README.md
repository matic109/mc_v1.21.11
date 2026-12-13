# Matictf Client

A client for Minecraft Java Edition **1.21.11**, available as a Windows executable loader or a Fabric mod. Open the in-game interface with **Right Shift** to browse modules, adjust their settings, and manage the client configuration.

![Matictf Client GUI](gui_preview.png)

## Modules

The module list below reflects the categories and names currently registered in the in-game GUI. Some modules may be experimental or may not work on every server.

### Combat

* AimAssist
* AutoMace
* BreachSwap
* LungeSwap
* PearlCatch
* Auto Aggro Pearl
* BowAimbot
* Auto Clicker
* Auto Jump Reset
* AutoTotem
* Auto Crystal
* Auto XP
* Auto Hotbar
* Anchor Macro
* Auto Hit Crystal
* Auto Inventory Totem
* Reach
* Trigger Bot
* SpearMaceDTap
* InstaCart
* Blink
* W-Tap
* S-Tap
* AutoShieldBreaker
* Crystal Optimizer

### Visuals

* Target HUD
* ESP
* Tracers
* NameTags
* Chams
* HurtCAM
* Fullbright
* Item ESP
* Freecam
* Armor HUD
* Custom Visuals

### Misc

* Fake Lag
* Fast Place
* AutoDHand
* Bypass
* AutoTool
* AutoWalk
* Scaffold
* X-Ray

### Blatant

* KillAura
* Fly
* Speed
* Jesus
* NoFall
* Nuker
* Criticals
* Timer
* Velocity
* BackTrack
* Silent Aim
* Hit Flick
* ChestStealer
* AutoArmor
* NoSlow

### DONUT

* BlockESP
* Base Finder
* Staff Detector
* Auto Ore Miner

## Interface and controls

* Press **Right Shift** to open or close the GUI.
* Choose **Combat**, **Visuals**, **Misc**, or **Blatant** in the sidebar to view that category.
* Use the search field to find modules.
* Click a module's switch to enable or disable it.
* Right-click a module card (or use its information control) to expand its settings. Adjust switches and sliders in the expanded panel.
* Click a keybind badge to assign a key; press **Escape** to clear it.
* Use the **Theme**, **Configs**, and **Settings** pages for available appearance and configuration options.

Module availability and settings vary. Changes to module state and settings are stored in the client configuration.

## Requirements for the Fabric JAR

* Minecraft Java Edition **1.21.11**
* **Java 21**
* Fabric Loader
* Fabric API for Minecraft 1.21.11

## Install a built mod

For the **single Windows executable**, use the included [Launcher.exe](launcher/dist/Launcher.exe) while Minecraft Java 1.21.11 is running. The loader attaches the embedded client to the selected game process; press **Right Shift** when activation completes. This path needs no files in `mods` and works without Fabric. A Java 21 x64 JDK with the Attach API is required. To build the executable, install Java 21 x64 and MSYS2 UCRT64 with `g++` and `windres` on `PATH`; see [launcher/README.md](launcher/README.md).

The loader can also be used from PowerShell for diagnostics:

```powershell
.\launcher\build.ps1 -OutputName Launcher.exe
.\launcher\dist\Launcher.exe --list
.\launcher\dist\Launcher.exe --inject <minecraft-process-id>
```

Use `--target <minecraft-process-id>` to open the loader for one selected game.
The executable validates the embedded payload and reports activation only after
the game acknowledges the matching build. Close Minecraft before replacing the
executable with a build containing a different payload.

AutoMace uses manual aiming and retains its weapon switching and shield sequence settings. Recorded Grim/NCP flags and test limitations are documented in [docs/anticheat-flags](docs/anticheat-flags/README.md).

1. Install Fabric Loader for Minecraft 1.21.11 and launch the Fabric profile once.
2. Download or build `matictf\_client.jar` (see below).
3. Place the JAR in the `mods` folder for the Minecraft instance. Also place the matching Fabric API JAR in that folder.
4. Launch Minecraft with the Fabric profile and press **Right Shift** in-game.

## Build from source

Install a Java 21 JDK, then run the Gradle wrapper from the project directory. Gradle will download the required build dependencies on the first run.

**Windows (PowerShell or Command Prompt):**

```powershell
.\\gradlew.bat build
```

**Linux or macOS:**

```sh
./gradlew build
```

The built mod is `build/libs/matictf\_client.jar`. The sources JAR, if generated, is not the mod to install.

## Project details

* Minecraft: 1.21.11
* Mod loader: Fabric
* Language: Java 21
* Gradle wrapper included

