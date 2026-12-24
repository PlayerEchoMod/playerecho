# PlayerEcho

**English** / [简体中文](README.zh-CN.md)

<p align="center">
  <img src="https://raw.githubusercontent.com/PlayerEchoMod/.github/main/profile/playerecho.webp?v=cb2e9692" alt="PlayerEcho bots fighting on the ground and in the air, with TNT minecarts and Nether portal sieges.">
</p>

**PlayerEcho** (`playerecho`) is a Minecraft **1.21.11 Fabric** mod that adds human-like bot players powered by a self-hosted `BotPlayer` (no Carpet dependency). Bots fight and move strictly through vanilla client inputs—keys, mouse clicks, hotbar swaps, and look angles—whether you are practicing 1v1 PvP or commanding multi-squad armies.

**Current release**: `0.9.10+mc1.21.11-fabric` · [GitHub Releases](https://github.com/PlayerEchoMod/playerecho/releases) · [Commands](docs/COMMANDS.md) · [Kit Protocol](https://github.com/PlayerEchoMod/protocol) · [Architecture](ARCHITECTURE.md) · [Docs Index](docs/README.md)

If you enjoy PlayerEcho, a star on this repository helps other players find it.

---

## For Players & Users

### Requirements & Installation

- **Minecraft**: Java Edition `1.21.11`
- **Mod Loader**: Fabric Loader `>= 0.16.0` (tested on `0.20.1`) + [Fabric API](https://modrinth.com/mod/fabric-api)
- **Java**: Java 21+
- **Carpet** *(optional)*: not required; if installed, map datapack `/player` bots continue to coexist.

Download `playerecho-<version>.jar` from [GitHub Releases](https://github.com/PlayerEchoMod/playerecho/releases) and drop it into your `mods/` folder.

### Quick Start

All commands live under `/playerecho` (short alias `/pecho`, requires OP level 2). Run `/pecho help` at any time—every listed command can be clicked to pre-fill chat.

**Option 1 — Spawn a solo bot or start a 1v1 spar**

```text
/pecho bot Echo spawn at ~3 ~ ~ kit mctiers sword tier 2
/pecho bot Echo attack @s
```

Or launch a structured 1v1 PvP spar (auto-equips matching kits, resets health/hunger, prints a post-fight breakdown). Survival / Adventure only; starting the fight replaces your inventory and armor (and your ender chest if the kit has one), and nothing is restored afterwards:

```text
/pecho dev spar player preset:null:commander kit sword tier 1
```

**Common spawn / spar parameters** *(any order, Tab-completed)*:
- `player <preset>` — inherit kit, style, proficiency, and skin from a preset bot (e.g. `preset:person:Wemmbu`, `preset:null:commander`).
- `kit <kit>` — override equipment (`mctiers sword|mace|nethop|pot|axe|uhc|smp`, `person:Wemmbu`, `eras <family> <era>`, or `custom <n>`).
- `tier <0–5>` — skill level (`1` strongest, `5` weakest; `0` has no mistakes or reaction time, in testing).
- `style <id>` / `proficiency <id>` — override combat style or proficiency (`preset:<id>` or `custom:<n>`).
- `skin <skin>` — `vanilla`, `null`, `wraith`, built-in character name, or Mojang username (looked up in the background, vanilla skin when not found).
- `at <x> <y> <z>` / `tag <tag>` / `team <team>` — spawn position, vanilla entity tag, and vanilla scoreboard team (teammates never fight each other).
- `ffa` — free-for-all flag: automatically treats all non-teammate players and bots as hostile on spawn.

**Option 2 — Lead an army with the commander panel**

1. `/pecho give totem` — receive the Totem of NULL.
2. `/pecho demo` — spawns a demo gate with 6 soldiers and 1 general (`/pecho demo restore` reverts your settings).
3. Right-click while holding the totem (or run `/pecho army`) to open the chest-menu commander panel.
4. Use `/pecho kit` to browse/claim built-in or custom kits, and `/pecho summon` to summon named characters.

See [`docs/COMMANDS.md`](docs/COMMANDS.md) for the complete command reference.

### Core Features

- **Human-like Combat Brain**: One shared brain across all units, differentiated by kits, proficiency levels (`1` strongest to `5` weakest), and per-bot habits. Covers melee (crit timing, sprint reset, shield break, hit-select, strafing), aerial mace & firework spear combat (wind charge lifts, pearl-wind, elytra dives & re-climbs, density/breach swaps, chestplate swaps), shield/blast defense, healing, and pearl/wind escapes.
- **Squads & Army Control**: Up to 27 squads with independent engagement stance (`active` / `passive` / `ceasefire` + primary targets), movement orders (`area` / `follow` / `patrol`, each with an optional radius), and ceremony postures; cross-dimension portal following; template squads and reinforcement pools.
- **Siege & Special Weapons**: NULL Strike gate sieges, Wither Orbital Cannons, TNT Minecart barrages, Pearl Crew transport, Orbital/Wolf Cannon rods, ten built-in factions (NULL, Nether Kingdom, LAW, Cindercrest, Mafia, Kingdom of the Caves, Soul Keepers, Mist, Pirates, Zam Empire), and custom factions and kits.
- **Terrain & Movement**: Pathfinding with bridging, pillaring, digging, ledge protection, safe descent (water/pearl/wind/elytra), and End island combat.
- **Custom Kits via Datapacks**: Define custom kits and randomized kit rules with data packs—see [PlayerEchoMod/protocol](https://github.com/PlayerEchoMod/protocol) (MIT) for the Kit v1 specification, JSON schemas, examples, and validator.
- **Upgrading Older Worlds**: If you load a pre-`0.9.9` save (`fakesoldiers.json` or legacy `playerecho.json`), open the developer panel (`/pecho dev`) and click **Migrate Legacy Configs** to safely upgrade world settings, cannon/TNT presets, and player kits (automatic `.bak` / `.legacy.bak` backups are kept).

---

## For Developers

### Design Contract

- **One brain + kit = real player**: Every action goes through vanilla client inputs (`docs/INPUT.md`). No server-side teleports, velocity overrides, or inventory cheats.
- **Pure brain layer**: `common/src/main/java/.../brain/` is decoupled from Minecraft server internals and verified by `:common:checkBrainPurity`.
- **Layered architecture**: Facts → Situation → Need (utility currency) → Skill → Atom.

### Build & Test

Requires **JDK 21**.

```bash
# Full build: compiles common + fabric, runs ~4,200+ unit & architecture tests,
# verifies brain purity, mace inputs, and JAR load check
./gradlew build

# Fast GameTest smoke suite (19 environments)
./gradlew runGameTest -PgtOrder=tools/gt/smoke.txt
```

> **Note on GameTests**: The public repository excludes three private/third-party terrain fixtures (`city_gods_1120.bin.gz`, `tower_1115.txt.gz`, `roof_1115b.txt.gz`). The smoke suite passes out of the box; the 11 affected dev-only GameTest environments are listed in [`CONTRIBUTING.md`](CONTRIBUTING.md).

### Repository Map & Reading Order

| File | Purpose |
|---|---|
| [`ARCHITECTURE.md`](ARCHITECTURE.md) | Module split (`common` / `fabric`), package layers, single-tick data flow, and test-enforced invariants |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Build/test workflow, excluded terrain fixtures, and contribution rules |
| [`docs/README.md`](docs/README.md) | Full index of behavior and system design documents |
| [`docs/COMMANDS.md`](docs/COMMANDS.md) | Single source of truth for commands, permissions, and panel flows |
| [`docs/CONSTRAINTS.md`](docs/CONSTRAINTS.md) | Project-wide engineering constraints to check before modifying code |
| [`docs/INPUT.md`](docs/INPUT.md) | Vanilla client input contract |
| [`THIRD_PARTY.md`](THIRD_PARTY.md) | Dependencies, Carpet MIT notice, asset attribution, and community contributions |

---

## Credits & Development Notes

- **Community Contributions**: Thanks to **Elenisil-星辰月** (pearl cannon, wither orbital cannon, and nine mechanics adopted from PlayerEcho-Plus; see [`THIRD_PARTY.md`](THIRD_PARTY.md)) and to the many community players who authored kits. If you would like to be added to the credits, please open an Issue.
- **Development Process**: Most of the code is written with AI coding assistants under the author's game design, behavioral tuning, and final acceptance. Realism is calibrated against recorded human matches and enforced by ~4,200+ unit tests and in-game GameTests.

## License

The code is licensed under the **GNU General Public License v3.0 (`GPL-3.0-only`)**; see [`LICENSE`](LICENSE). Third-party notices are in [`THIRD_PARTY.md`](THIRD_PARTY.md). Names, skins, and data owned by others (see the Rights Notice below) are not covered by this license.

## Rights Notice

Minecraft player names and UUIDs, player skin textures, character / faction / event names and lore from the Unstable SMP series, community-authored kit data, NULL-Strike portal layouts, LawFight map compatibility strings, Unstable Universe wiki references, and designs inspired by other datapacks belong to their respective authors and rights holders. This project is not affiliated with Mojang, Unstable SMP, or its creators. If you believe any material in this repository infringes your rights, please open an Issue and it will be verified and removed promptly.
