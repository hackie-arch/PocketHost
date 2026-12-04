# PocketHost

Run a Minecraft: Java Edition server on your Android phone or tablet. No PC, VPS or port forwarding.
Original code (not affiliated with Mojang, Microsoft or any other app).

> **Status: first draft, never compiled or run on a device.** It was written without an Android
> SDK, so expect to fix a few build errors and runtime snags. The riskiest part is the on-device
> Java runtime installer (see *How it works*). If something fails, copy the error text and send it back.

## What it does

| Area | Features |
|---|---|
| **Servers** | Paper, Purpur, Fabric, Vanilla, or your own `.jar`. Version picker, one-tap download with checksum check |
| **Java** | Downloads an Android build of OpenJDK 17/21/25 on its own (picks the version Minecraft needs) |
| **Public address** | Built-in tunnel (bore protocol, default relay `bore.pub`) so friends join without port forwarding. Relay and port are configurable |
| **Console** | Live log, command box, quick-command chips |
| **Plugins / mods** | List, enable/disable, delete, add from phone, search and install from Modrinth |
| **Backups** | One-tap or scheduled (hourly to daily), keep last N, restore, export/import as zip. Works while the server runs |
| **Phone health** | Battery %, temperature, thermal state, server RAM and CPU. Auto-stops the server when the phone gets too hot or the battery is low |
| **Reliability** | Foreground service with wake locks, auto-restart after crashes (max 3 per 10 min), notification with a Stop button |
| **Server options** | MOTD, players, view/simulation distance, difficulty, game mode, online-mode, whitelist, PvP |

## Build the APK

**Option A: Android Studio (PC/Mac/Linux)**
1. Unzip, then *File > Open* the `PocketHost` folder. Let Gradle sync (needs internet).
2. *Build > Build APK(s)*, or press Run with your phone connected.

**Option B: GitHub (no local setup)**
1. Create a new GitHub repository and upload the *contents* of this folder (keep the `.github` folder).
2. Open the **Actions** tab, run **Build APK**, and download the `PocketHost-debug-apk` artifact.
3. Copy the `.apk` to your phone and install it (allow "install unknown apps").

## First run

1. **Setup tab**: pick Paper and a Minecraft version, tap *Download and install*. It also installs Java
   (about 300 MB, a few minutes). Keep the app open until it says "All set".
2. Switch on *I accept the Minecraft EULA* (read it first: https://aka.ms/MinecraftEULA).
3. **Home tab**: tap *Start server*. First start takes a few minutes while the world is generated.
4. Friends on your Wi-Fi join with the address shown. For everyone else, switch on *Public address*.
5. Setup tab: tap *Allow running in the background*, and exclude PocketHost from battery saver.

## How it works (and why it is a side-load app)

- Android 10+ blocks apps that target a new SDK from running programs they downloaded. This app targets
  SDK 28 on purpose (the same trick Termux uses), so it **can't be published on Google Play**, but it
  installs and runs fine on current Android versions.
- The Java runtime is the Android-built OpenJDK from the public Termux package repository. The app
  reads the package index, downloads the JDK and its libraries, and unpacks them into its private storage.
- Server files are downloaded from official sources at runtime (PaperMC, PurpurMC, FabricMC, Mojang).
  Nothing from Mojang is bundled, which keeps with the Minecraft EULA.

## Troubleshooting

- **"Test" in Setup fails**: the Java install didn't work. Send me the output shown on screen.
- **Server stops by itself after a while (Android 12+)**: Android's "phantom process killer" may be killing it.
  Android 14+: Developer options > *Disable child process restrictions*. Android 12/13: run once from a
  computer with USB debugging:
  `adb shell settings put global settings_enable_monitor_phantom_procs false`
- **Lag**: lower *view distance* and *simulation distance* in Setup, give the server more memory, keep the
  phone cool and plugged in.
- **Players can't join through the public address**: the relay is a free community service and may be
  busy or down. You can run your own relay (`bore server`) and enter it in Setup.
- **Version list or download fails**: check your internet connection and try again.

## Good to know

- Before publishing your fork, change `Http.UA` in `Util.kt` to your own project URL (PaperMC asks API
  clients to identify themselves).
- The public relay only forwards TCP, so it works for Java Edition, not Bedrock.
- Keep `online-mode` on, and use the whitelist when your server is reachable from the internet.
- Run it plugged in. A phone under constant load gets hot and battery wear is real.
