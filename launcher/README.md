# Matictf Client Loader

Open the included `dist/Launcher.exe` while Minecraft Java **1.21.11** is running. The loader finds the game and displays a rounded charcoal panel with the centered **Matictf** title and a green progress line. The line follows actual loading progress. After Minecraft acknowledges activation, it fills completely and the window closes automatically. Press **Right Shift** in Minecraft to open the client.

There is no Prepare screen, bootstrap installation, or restart step. The executable embeds the client, agent, mappings, images and fonts. It extracts its working files under `%LOCALAPPDATA%\MatictfLauncher\payload`; it never installs files into the game's `mods` folder. Vanilla does not need Fabric Loader or Fabric API.

If several Minecraft windows are open, choose the intended window and click **Load into game**. With one window, loading starts automatically. If the game is not running yet, the loader waits for its window. The top-right **X** cancels pending loading and closes the panel; the adjacent button minimizes it. Errors stay visible and **Open log** opens the diagnostic output. Reopening the EXE for an active game confirms activation and closes automatically.

The panel follows the 758 × 437 reference, scales with monitor DPI and smaller desktops, and remains smaller than the work area. Drag its upper area to move it. Cancelling revokes the request before client activation; an already completed activation remains active.

## Requirements

- Windows 10/11 x64 and Minecraft Java 1.21.11 on a 64-bit Java 21 JVM.
- A Java 21 x64 **JDK**, including the Attach API, available through `JAVA_HOME`, `PATH`, or the normal Java installation directories.
- Run the loader and game under the same Windows account. The game JVM must permit dynamic attachment.

The loader maps its payload to the game's runtime names and retransforms existing method bodies. It does not use startup mixins for the runtime path. A small JDK-only bridge is shared through the JVM bootstrap loader so Fabric's isolated game loader and vanilla resolve the same callback classes. The bridge is embedded in the EXE and extracted automatically. Versions other than 1.21.11 and clients that change the expected game methods are unsupported. Update the client by closing Minecraft before loading a new executable.

Assets reload once during attachment. Configuration and profiles continue to live in the instance's `config\matictf` directory. The normal Fabric mod can still be built separately.

## Build

Install Java 21 x64 and MSYS2 UCRT64 with `g++` and `windres` on `PATH`, then run:

```powershell
.\launcher\build.ps1 -OutputName Launcher.exe
```

Output: `launcher\dist\Launcher.exe`. Without `-OutputName`, the build script defaults to `MatictfLauncher.exe`. Only the executable needs to be copied to another Windows machine meeting the requirements above. C++ builds with C++20, strict warnings and static compiler runtime libraries.

## Diagnostics

```powershell
.\Launcher.exe --list
.\Launcher.exe --inject 12345
.\Launcher.exe --target 12345
.\Launcher.exe --build-id
```

`--target` opens the animated loader for one specific process. `--inject` performs attachment without the GUI and exits with 0 after a validated acknowledgement, 1 for an attachment failure, or 2 for invalid arguments. Logs are saved under `%LOCALAPPDATA%\MatictfLauncher\logs`.

The game acknowledges its payload build, module count and activation count before the loader reports success. A failed installation removes its runtime transformer and restores the original method bodies. The loader does not terminate Minecraft.

If an older executable crashed Fabric with `NoClassDefFoundError: dev/mccheat/attach/HookDispatch`, close that game process and use the rebuilt EXE. The loader now checks shared bridge visibility before changing game methods; a failed visibility check returns an attachment error without installing hooks.

## Verification

From the logged-in Windows desktop:

```powershell
.\launcher\verify.ps1 -ExecutablePath launcher\dist\Launcher.exe
.\launcher\verify.ps1 -Mode Fabric -LoaderVersion 0.19.5 -ExecutablePath launcher\dist\Launcher.exe
```

The bytecode check can also run without opening the game:

```powershell
.\gradlew.bat --init-script launcher/runtime-check.init.gradle checkRuntimeBytecode
.\gradlew.bat --init-script launcher/runtime-check.init.gradle checkRuntimeBridge
```

The default run launches a disposable **vanilla** 1.21.11 game with no Fabric Loader and no `mods` directory. `-Mode Fabric` runs a separate production Fabric instance with Fabric API and no startup client mod. Both exercise the actual EXE, game acknowledgement, duplicate attachment, incompatible-build rejection, embedded assets, profile storage, Right Shift input, gameplay behavior assertions and every module's tick/render path at default, minimum and maximum settings. Test agents stay outside the shipped payload. `checkRuntimeBridge` reproduces Knot's parent-loader isolation without opening a game window.

Reports and screenshots are under `build\runtime-check\results` for vanilla and `build\runtime-check\fabric-results` for Fabric. In each directory, `native-result.txt` and `result.txt` must both contain `PASS`. See [VERIFICATION.md](VERIFICATION.md) for recorded observations and limits.
