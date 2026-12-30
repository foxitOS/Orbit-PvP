# Orbit PvP

**One planet, two teams, up to 32 live sectors.** Host a persistent PvP campaign from the Mindustry desktop menu. Pick your maps, set the cost of each landing and route supplies between bases while battles continue in other sectors.

**[Download Orbit v1.1.2](https://github.com/foxitOS/Orbit-PvP/releases/download/v1.1.2/Orbit-v1.1.2.jar)** · [Release notes](releases/v1.1.2.md) · [SHA-256](releases/Orbit-v1.1.2.jar.sha256) · [Build from source](#build-from-source)

| Target | Details |
| --- | --- |
| Game | Mindustry desktop 160.9, tested locally on Windows |
| Mod | Orbit PvP 1.1.2, release tag `v1.1.2` |
| Multiplayer | Steam invites or direct IPv4. Install the same Orbit version on the host and every client. |
| Interface | Russian in-game labels, translated below |

> **Testing status:** The sector transport and UPnP logic have local tests. A two-account Steam session and Internet play through a physical router still need verification.

## Install

**Updating from 1.1.0 or 1.1.1?** This release fixes a Steam lobby access crash on the standard desktop client and includes the host startup fix for the bundled Windows runtime. If Mindustry disabled the mod after the crash, re-enable Orbit PvP in Mods and restart the game.

1. Download **Orbit-v1.1.2.jar**. The GitHub source archive is for developers.
2. Save and stop any running planet. Close Mindustry and move older Orbit JAR or ZIP files out of the active `mods` directory. Keep your `orbit-pvp` folder.
3. Place the JAR in `mods`, start Mindustry and look for **Orbit PvP** on the main menu. You can also use the game's local mod importer and restart.

The active data directory contains `last_log.txt`. On Windows, check the game's `saves` directory or `%APPDATA%\Mindustry`. Back up `orbit-pvp/games` before updating an existing campaign.

## Play your first match

### Host

Open **Orbit PvP**. Keep the starter maps for a first match or choose 2–32 maps. The first map is the entry sector. Set your player name and select **Запустить** (Start). Orbit starts a local process for each sector and connects you to sector 1 when they are ready.

### Invite a Steam friend

1. Both players launch Mindustry through Steam with Orbit **1.1.2** enabled. Turn on the Steam overlay. The guest should be at the main menu.
2. On the host, press **F6 → Пригласить в Steam** (Invite via Steam). The button is also on the running host's panel. Choose a friend in the native Steam overlay.
3. The guest accepts the invitation in Steam. Orbit uses a private lobby and a Steam P2P connection to reach the starting sector. Use **F6** to travel. Leave UPnP off when using Steam.

Steam invites require a compatible desktop build with Steam support. If the button is missing, check how the game was launched and look for the Orbit Steam startup message in the client log.

### Share an IP address

Choose **Скопировать IP** (Copy IP) on the planet map or host panel. On a shared LAN, copy the local address. For a different network, see [Internet play](#internet-play) below. Share the address privately.

### Join by IP

Open **Orbit PvP → Войти по IP** (Join by IP). Enter your name, select **Вставить IP** (Paste IP) or type the address, then select **Войти по IP**. Use the first sector's address. A bare IPv4 address uses port `6567`.

### Expand and save

| In-game control | Action |
| --- | --- |
| **Карта планеты** or **F6** | View sectors, bases and preparation timers. |
| **Высадиться** | Pay the landing cost and choose cargo for a new sector. |
| **Перейти** | Travel to a sector your team has unlocked. |
| **Направить пусковые площадки** | Send launch pad shipments to another friendly base. |
| **Сохранить и остановить** | Save the planet and stop all sectors from the host panel. |
| **Партии** | Pick a saved planet to resume. |

Leaving a sector for the main menu keeps the planet running. To finish a session, return to **Orbit PvP** and use **Save and stop**.

## Internet play

For direct IP play outside your LAN, the host needs a reachable IPv4 address. To request temporary port forwarding, open **Скопировать IP → Открыть порты (UPnP)** and confirm the port range. Only use this option on a router you are authorized to manage. Anyone who can reach the exposed ports can attempt to connect.

If the router confirms the mappings, select **Копировать внешний IP** (Copy external IP). This copies the router's reported address and starting port. It does not test reachability from the Internet. If your provider uses carrier-grade NAT or the router lacks support for temporary UPnP mappings, try a Steam invitation.

Choose **Отключить UPnP** to stop forwarding. Orbit requests 15-minute leases, renews them during play and attempts to remove its own mappings when the host stops. If the game crashes or cleanup fails, check your router. Orbit leaves OS firewall settings unchanged.

Each sector uses one consecutive port for both TCP and UDP. With a starting port of `6567` and three sectors, players enter on `6567` and travel on `6568` and `6569`. If joining works but travel fails, check whether the destination port is reachable at the same address.

| Symptom | First check |
| --- | --- |
| The host cannot enter | Wait for every sector to finish loading. Reopen Orbit PvP and choose **Подключиться** (Connect). |
| A friend cannot enter sector 1 | Check the starting port, the address and whether both devices can reach each other. A private LAN address normally works only within that network. |
| Incompatible build or outdated server | Compare Mindustry builds and Orbit versions. Check for duplicate mod archives and inspect the `Orbit builds` line in the sector log. |

For diagnostics, check `last_log.txt` and `orbit-pvp/games/<game-id>/s<number>/orbit.log` in the active data directory. Remove addresses, names, IDs and personal paths before sharing excerpts.

## Build from source

Use a JDK with Java 17 support, PowerShell and your local Mindustry 160.9 desktop JAR. From the project root, run the following command with the actual path to your game JAR.

```powershell
./build.ps1 -GameJar 'C:\Games\Mindustry\jre\desktop.jar' -Test
```

For a standalone installation, pass its `Mindustry.jar` instead. The script runs `javac --release 17 --limit-modules java.base -encoding UTF-8 -proc:none`, packages `orbit/`, `mod.json` and `src/`, then runs tests with local sockets and a simulated router. The output is `build/Orbit-1.1.2.jar`. The distribution file is named `Orbit-v1.1.2.jar`.

The host uses the installed game engine. No separate server download is required. Each sector runs its own JVM, so start with a small planet on machines with limited memory.
