<div align="center">

<img src="docs/images/banner.png" alt="AutoRevenant — Hypixel SkyBlock Revenant Horror T4 & T5 Auto Slayer Banner" width="100%"/>

# AutoRevenant — Hypixel SkyBlock Revenant Horror T4 & T5 (Atoned Horror) Auto Slayer (MC 26.2 Fabric)

**Automated Revenant Horror Tier IV & Tier V (Atoned Horror) Zombie Slayer Mod for Minecraft 26.2 Fabric — featuring Smart Hub Crypts & Golden Ghoul Patrol, TNT & Thermonuclear Blast Dodge, AOTS Weave, Auto-Maddox/Abiphone Questing, World ESP & Watchdog Failsafes.**

[![Release](https://img.shields.io/github/v/release/tiger3123/AutoRevenant-Hypixel-Skyblock?style=for-the-badge&color=e11d48&label=Latest%20Release)](https://github.com/tiger3123/AutoRevenant-Hypixel-Skyblock/releases/latest)
[![Minecraft](https://img.shields.io/badge/Minecraft-26.2-22c55e?style=for-the-badge)](https://fabricmc.net/)
[![Loader](https://img.shields.io/badge/Fabric-0.19.5%2B-38bdf8?style=for-the-badge)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-25-f59e0b?style=for-the-badge)](https://adoptium.net/)
[![License](https://img.shields.io/badge/License-MIT-64748b?style=for-the-badge)](LICENSE)

[Download Latest JAR](https://github.com/tiger3123/AutoRevenant-Hypixel-Skyblock/releases/latest) • [Feature Showcase](#-visual-feature-overview) • [State Machine](#-combat-state-machine) • [Keybinds](#-keybinds--controls) • [Installation](#-installation--requirements)

</div>

---

> [!IMPORTANT]
> **Hypixel Zombie Slayer (Revenant Horror T4 & Atoned Horror T5) Auto Slayer** for **Minecraft Java 26.2 Fabric**. Engineered for fast Hub Crypts XP/hour with automated Golden Ghoul routing, configurable Thermonuclear survival strategies, Axe of the Shredded weaving, and built-in anti-staff failsafes.

---

## Visual Feature Overview

<div align="center">
  <img src="docs/images/features.svg" alt="AutoRevenant Features and Hub Crypts Slayer HUD Overview" width="100%"/>
</div>

---

## Core Features

### 1. Revenant Horror T4 & Atoned Horror T5 Combat Engine
- **Axe of the Shredded (`AOTS`) Weave Modes**: Choose between `MELEE_ONLY` (save mana), `AUTO_WEAVE` (right-click throw + melee), or `AGGRESSIVE_WEAVE` for maximum DPS.
- **Reaper Armor Enrage & T4 Fire Veil**: Optional **Reaper Armor** Enrage sneak trigger on boss spawn plus **Fire Veil Wand** activation on Tier IV fights.
- **Smart Magic Find Weapon Swap**: Automatically swaps to your Magic Find blade (e.g., Daedalus Axe) when boss HP drops below a configurable threshold (default `8%`).
- **Tethered Survival & Utility**: Auto-triggers **Wand of Atonement**, **Florid Zombie Sword**, **Power Orb** (with configurable `orbTetherRadius`), **Wither Cloak Sword**, and **AOTV/AOTE** gap-closers.

### 2. TNT Rain Avoidance & 4-Mode Thermonuclear Strategy
- **T5 TNT Rain Prediction (`TntDodgeCalculator`)**: Scores live TNT projectile/warning danger levels and kites cleanly away from lethal blast zones when enabled.
- **4 Selectable Thermonuclear Strategies**:
  - `FACETANK_MELEE` — Keep melee pressure when gear/ehp allows facetanking.
  - `GREEDY_THEN_EVACUATE` — Burst for `2.5s` before backing out to safe distance.
  - `IMMEDIATE_EVACUATE` — Instantly retreat outside `thermoSafeDistance` (`> 9.5m`) via movement or AOTV.
  - `FINISH_IF_KILLABLE` — Stay in if the boss will die before detonation, otherwise evacuate.

### 3. Hub Crypts Patrol Planner & Miniboss Priority
- **4 Patrol Area Modes (`CryptAreaMode`)**:
  - `CRYPTS_ALL` — Seamless Crypt Ghoul + Golden Ghoul loop.
  - `CRYPT_GHOULS_ONLY` — Skip Golden Ghouls for focused lanes.
  - `GOLDEN_GHOUL_ROOM` — Prioritize high-XP Golden Ghoul spawns.
  - `GRAVEYARD_SURFACE` — Include Graveyard surface zombies.
- **Miniboss Target Priority**: Automatically locks **Revenant Champion**, **Deformed Revenant**, and **Atoned Champion** minibosses for rapid boss spawns.
- **Hybrid Pathing**: Uses `CryptGridPathfinder` and **Baritone 1.19.0** routes for smooth tunnel navigation without getting snagged on crypt pillars.

### 4. Auto-Maddox Quest Loop, World ESP & Failsafes
- **Hands-Free Quest Restart**: Supports **Hypixel Auto-Slayer (Slayer 6+)** auto-detection, **Abiphone GUI**, `/call slayer`, `/call maddox`, and **Maddox Batphone**.
- **3D World ESP & Observer HUD (`F6`)**: Renders breadcrumb trails, destination boxes, boss hitboxes, TNT danger markers, and Thermonuclear radius rings alongside the live telemetry HUD.
- **Humanized Kinematics & Watchdog Protection**: Minimum-jerk Bézier aim (`HumanAimEngine`), stochastic click/strafe timing (`StochasticInputEngine`), and multi-mode `WatchdogDetector` failsafe (`PAUSE_ONLY`, `LOBBY_ONLY`, `LOBBY_AND_DISCONNECT`).

---

## Combat State Machine

```mermaid
flowchart LR
    PATROL["WAIT / Crypt Patrol (Crypts & Golden Ghouls)"] --> APPROACH["BOSS APPROACH (AOTV / Baritone / Miniboss)"]
    APPROACH --> DPS["BOSS DPS MELEE (AOTS Weave + Fire Veil + MF Swap)"]
    DPS --> TNT["TNT DODGE KITE (Blast Danger Avoidance)"]
    DPS --> THERMO["THERMONUCLEAR (Facetank / Greedy Burst / Evacuate >9.5m)"]
    TNT --> DPS
    THERMO --> DPS
    DPS --> QUEST["AUTO LOOT & QUEST (Auto-Slayer / Abiphone / Batphone)"]
    QUEST --> PATROL
```

---

## Keybinds & Controls

| Key | Action | Description |
| --- | --- | --- |
| `J` | **Toggle Auto Revenant** | Starts/stops the Hub Crypts & Revenant Slayer engine |
| `Right Alt` | **Open Config Menu** | Opens the in-game Revenant settings UI |
| `Y` | **Emergency Abort** | Immediately cuts all movement/inputs and locks safety abort |
| `F6` | **Toggle Revenant HUD** | Shows or hides the Revenant Observer overlay |

*All bindings can be customized in **Options → Controls → Key Binds**.*

---

## Installation & Requirements

1. Install **Minecraft Java `26.2`** with **Fabric Loader `>= 0.19.5`** and **Java `25`**.
2. Install required dependencies in your `mods/` folder:
   - **Fabric API** (`0.161.0+26.2` or compatible `26.2` build)
   - **Baritone Unoptimized Fabric `1.19.0`** *(required dependency for crypt navigation)*
3. Download **`autoRevenant-1.0.5+26.2.jar`** from the [**Latest GitHub Release**](https://github.com/tiger3123/AutoRevenant-Hypixel-Skyblock/releases/latest).
4. Drop the `.jar` into `.minecraft/mods/` (or your Modrinth profile `mods/` folder) and launch Minecraft.

### Building from Source

```bash
REVENANT_MINECRAFT_JAR=/path/to/26.2.jar \
REVENANT_CLIENT_CP_FILE=/path/to/client.cp \
REVENANT_FABRIC_MODULES=/path/to/fabric-deps \
REVENANT_BARITONE_JAR=/path/to/baritone-unoptimized-fabric-1.19.0.jar \
bash build.sh
```

---

## Hypixel SkyBlock MC 26.2 Automation Suite by [@tiger3123](https://github.com/tiger3123)

| Mod | Target Content | Highlights | Repository |
| --- | --- | --- | --- |
| **AutoVoidgloom** | Voidgloom Seraph **Tier IV** | Hitshield AOTV kiting, Crimson phase-skip, Yang Glyph & Laser solver, Observer HUD | [AutoVoidgloom-Hypixel-Skyblock](https://github.com/tiger3123/AutoVoidgloom-Hypixel-Skyblock) |
| **AutoRevenant** | Revenant Horror **T4 & T5** | Hub Crypts patrol, TNT & Thermonuclear dodge, AOTS weave, Auto-Maddox | [AutoRevenant-Hypixel-Skyblock](https://github.com/tiger3123/AutoRevenant-Hypixel-Skyblock) |
| **AutoZealotFarm** | Zealots & **Zealot Bruisers** | Smart Voidgloom Boss-Filter v3, Special Zealot priority, AOTE chain, CropFarm | [AutoZealotFarm-Hypixel-Skyblock](https://github.com/tiger3123/AutoZealotFarm-Hypixel-Skyblock) |

---

> [!WARNING]
> **Disclaimer**: Automation and macro modifications violate Hypixel's server rules ([Hypixel Allowed Modifications](https://support.hypixel.net/hc/en-us/articles/6472550754962-Hypixel-Allowed-Modifications)). This project is provided strictly for **educational and local/private testing purposes**. Use at your own risk.
