# Trace Scout Guide

> **Version:** Trace Scout `7.0.0` (Fabric, Java 25, Minecraft `26.3` & `26.2`)

---

## Table of Contents

1. [What Trace Scout Is (and Isn't)](#1-what-trace-scout-is-and-isnt)
2. [Installation & First-Time Setup](#2-installation--first-time-setup)
3. [How to Use Trace Scout](#3-how-to-use-trace-scout)
   - [Controls & Keybindings](#controls--keybindings)
   - [Menus & Screens](#menus--screens)
   - [Reading the HUD & Area Labels](#reading-the-hud--area-labels)
   - [Arrow Modes & Investigation Mode](#arrow-modes--investigation-mode)
   - [Hunting Workflows](#hunting-workflows)
   - [Cutting Noise & Training the Mod](#cutting-noise--training-the-mod)
   - [Performance Settings](#performance-settings)
   - [Command Reference](#command-reference)
   - [Integrations & Saved Files](#integrations--saved-files)
4. [How It Works Under the Hood](#4-how-it-works-under-the-hood)
   - [Architecture](#architecture)
   - [Two-Pass Chunk Scanning](#two-pass-chunk-scanning)
   - [Packet Hooks](#packet-hooks)
   - [New-Chunk & Old-Chunk Tracing](#new-chunk--old-chunk-tracing)
   - [Natural Structure Filtering](#natural-structure-filtering)
   - [Clustering & Scoring Math](#clustering--scoring-math)
   - [Entities, Map Banners & Terrain Delta](#entities-map-banners--terrain-delta)
   - [Performance Notes (7.0.0)](#performance-notes-700)
   - [Limitations](#limitations)

---

## 1. What Trace Scout Is (and Isn't)

**Trace Scout** is a client-side Fabric mod that looks at the chunks, entities, sounds, and block updates your game already receives. From that, it scores and points out signs of player activity like bases, stashes, strip mines, farms, portals, travel trails, and live player actions.

### Basics to keep in mind
- **Passive only:** Trace Scout never sends packets to the server. It only reads data the server already gives a normal vanilla client.
- **No exploits:** It does not crack world seeds, bypass anti-xray, or reveal vanished players.
- **Hints, not proof:** Everything is a weighted guess. One chest can be a decoy, and a bare dirt hut with no storage or lights won't leave much to detect.
- **Check server rules:** Plenty of SMP servers ban base-finding or radar mods, and servers can see the mod list your client reports. Check the rules first, and bind the **Panic** key if you want a quick off-switch.

---

## 2. Installation & First-Time Setup

### Requirements
- **Java:** JDK / JRE 25+
- **Loader:** Fabric Loader `0.19.5+`
- **Fabric API:** `0.163.0+26.3` for Minecraft 26.3, or `0.161.0+26.2` for Minecraft 26.2
- **Mod JAR:** Pick the JAR that matches your Minecraft version (`tracescout-7.0.0+26.3.jar` or `tracescout-7.0.0+26.2.jar`). The 26.2 JAR locks itself to `<26.3-` because 26.3 moved input from GLFW to SDL.
- **Optional:** JourneyMap (automatic waypoints), Xaero's Minimap (reflection waypoints), or Baritone (trail following / goto, only on servers that allow it).

### Quick 2-Minute Setup
1. **Press `X`** in-game. The first time you open a menu, Trace Scout shows a short welcome and rules notice. Click **I understand, open menu** to open the Quick Menu.
2. **Bind a few keys** in **Options -> Controls -> Trace Scout**:
   - **Panic** (unbound by default, and required before the menu's *Panic: hide everything* button will activate, so you can always turn it back off).
   - **Mark real base** and **Mark false alarm** (trains the mod on your server).
   - **Mute the area I'm looking at** (silences your own base or public builds in one press).
   - **Copy target coordinates** and **Cycle arrow mode** (handy while flying around).
3. **Pick a preset** (`X` -> **All settings** -> **System** or **Scoring**):
   - **Quiet:** Only big bases (`60%` threshold, `100` pts for 100%, `90%` ping). Good for busy servers.
   - **Balanced** *(default)*: Good all-around hunting (`40%` threshold, `60` pts for 100%, `80%` ping).
   - **SMP:** Slightly stricter than Balanced (`50%` threshold, `80` pts for 100%, `85%` ping) to cut down on casual builds.
   - **Anarchy:** High sensitivity (`30%` threshold, `40` pts for 100%, `70%` ping) to catch small stashes, pit stops, and raided structures.
4. **Turn on Per-Server Profiles** if you play on multiple servers (All settings -> **Library -> Per-server profiles**). Friends, watch list, and world seeds stay shared across servers while sensitivity and tool switches stay per server.
5. **Add your friends** (All settings -> **Library -> Friends**) so Trace Scout ignores teammates for sightings, placements, live activity, and sign names.
6. **Optional: enter the world seed** if the server shares it (`/tracescout seed <seed>`). In single-player, Trace Scout reads your world's seed automatically.

---

## 3. How to Use Trace Scout

### Controls & Keybindings

Only three keys are bound by default. All 16 live under **Controls -> Trace Scout**:

| Keybinding | Default | What it does |
|---|---|---|
| **Open quick menu** | `X` | Opens the two-column Quick Menu with common toggles and steppers. |
| **Open the chunk map** | `M` | Opens the full-screen Chunk Map. *(May clash with Xaero's World Map.)* |
| **Run terrain delta scan** | `N` | Probes around detected areas to spot altered terrain. |
| **Open full settings** | Unbound | Jumps straight to the searchable sidebar Settings screen. |
| **Toggle detection** | Unbound | Turns scanning and detection on or off. |
| **Toggle HUD** | Unbound | Shows or hides all HUD boxes and the on-screen marker. |
| **Cycle arrow mode** | Unbound | Cycles through the 7 arrow targeting modes. |
| **Toggle investigation mode** | Unbound | Locks or unlocks the arrow onto the area you are looking at. |
| **Copy target coordinates** | Unbound | Copies the current arrow target's coordinates to your clipboard. |
| **Panic: hide everything** | Unbound | Hides the HUD, stops scanning/Baritone/sounds/messages, and closes Trace Scout screens. Press again to restore. |
| **Mute the area I'm looking at** | Unbound | Permanently mutes the spot you're aimed at (per server). |
| **Mark area: real base** | Unbound | Boosts learned weights for this area's signals, stars it, and saves it. |
| **Mark area: false alarm** | Unbound | Lowers learned weights for this area's signals and mutes the spot. |
| **Open the summary** | Unbound | Opens the 3-tab Summary screen (*Leads*, *Activity*, *Session*). |
| **Follow old-chunk trail** | Unbound | Starts or stops Baritone following the active old-chunk trail *(session-only)*. |
| **Walk to the arrow target** | Unbound | Tells Baritone to walk near the current arrow target. |

### Menus & Screens

- **Quick Menu (`X`):** Fast toggles for Detection, HUD, Compass, Arrow mode, Investigation, Portal line, Placements, JourneyMap, Chunk tracing, HUD chunk map, and Low-cost mode, plus steppers for Radius, Confidence, Rescan interval, and Scan budget.
- **Full Settings (`X` -> All settings):** Searchable sidebar with 9 categories (*Overview, Tools, Detection, Mining, Scoring, Display, Library, Performance, System*) and collapsible category headers. Main numeric controls use sliders (confidence needed, scan radius, scan budget, keep FPS above, sighting min distance, presence radius, and HUD opacity/scale). Any setting you've changed turns gold and gets a small `↺` reset button. Hover any row to read its description at the bottom. Every click saves in the background.
  - Under **Detection -> Player activity**, **Sighting min distance** defaults to `0` so nearby players always show up. Raise it if you want close players hidden, and turn on **3D sighting distance** if players directly above or below you shouldn't count as right next to you.
  - The **Weights** screen has **Copy pack** and **Import pack** buttons to share your weights, tools, and scoring settings as one clipboard string.
  - Under **System**, **Open full guide** opens this guide in-game and **Save full guide** writes it to `config/tracescout/GUIDE.md`.
- **Summary (`X` -> Summary):**
  - **Leads tab:** Live and remembered areas ranked like *Best next area*, with **Arrow** (lock target), **Copy**, and **JM** (JourneyMap) buttons.
  - **Activity tab:** Active old-chunk trail, global world events, recent block placements/removals, watched-area changes, sounds, and player sightings.
  - **Session tab:** Play time, totals, chunk-age counts, learned weights, packet-hook and palette-check status, and scan timings.
- **Chunk Map (`M`):** Full-screen zoomable map of every chunk Trace Scout has judged:
  - **Orange** = old chunk (loaded previously by someone)
  - **Blue** = new chunk (just generated)
  - **Dark / checkered** = unknown age
  - Left-side layers: **Areas** (yellow to red by confidence), **Remembered**, **Map banners**, **World events**, **Players**, **Placements**, **Logout spots**, **Nether links**, **Old-chunk trail** (magenta line), and **Natural structures** (colored outlines, with a red `X` where player blocks broke a structure chain).
  - **Time slider:** Drag the `Time:` slider (from *All* down to 10s, minutes, or up to 6h) to filter sightings, placements, logout spots, and world events by age. Faint arrows connect each player's recent sightings into a path.
  - **Tools:** Type coordinates in **`Go to X, Z`** and press Enter or **Go** to jump there. Hold **Shift** and drag to draw a distance ruler (blocks, chunks, compass bearing, and matching Nether/Overworld coordinates). Click **`Save PNG`** to export the visible map to `config/tracescout/exports/`.
  - Click any marker or chunk to lock the arrow, copy coordinates, or send it to JourneyMap.
- **HUD Editor (`X` -> Move and resize HUD):** Drag any of the 4 HUD boxes (**Info**, **Compass**, **Chunk map**, **Performance**), scroll over a box or drag the **Size** and **Opacity** sliders, toggle backgrounds, or reset positions. Positions save as screen fractions so they stay put if you resize the window or change GUI scale.

### Reading the HUD & Area Labels

Each detected area shows a **confidence percentage (`0%` to `100%`)**, distance, direction, and tags:

| Tag / Indicator | Meaning |
|---|---|
| `Possible base (chests)` | At least 3 distinct strong signal types clustered together; the word in parentheses is the biggest contributor. |
| `Possible stash` | At least 70% of points come from storage (shulkers, ender chests, chests, barrels) with 10+ points and almost no beds, workstations, or farms. |
| `(inside a village)` | Inside a recognized natural structure, **but** with enough player-added blocks (furnaces, ender chests, beacons, extra chests, etc.) to stay above threshold. |
| `(might be a mineshaft)` | Grayed-out natural area (when *Natural areas* labeling is on). Explained by a natural structure; never pinged, remembered, or targeted by the arrow. |
| `[nether link]` | Matches a remembered area in the other dimension (Nether `x8` / Overworld `/8`). |
| `[old]` / `[new]` | Copper oxidation age hint from nearby unwaxed copper blocks (3+ blocks, 60%+ oxidized/weathered = `[old]`, 60%+ fresh = `[new]`). |
| `[Delta]` | Terrain Delta (`N`) found clustered terrain deviations nearby. |
| Red `+` / Orange `-` | Live block placement (`+`) or removal (`-`) near you, with the exact breaker (from block-crack packets) or nearest other player (a guess). |
| `Old-chunk trail: N chunks, end 340m NE` | Line of old chunks cutting through new terrain, usually a travel route. Shows `Old patch` if it's more of a blob than a line. |

> **Tip:** If you ever wonder why Trace Scout flagged or ignored a spot, look at it and run `/tracescout why`. It prints the exact signal breakdown, multipliers, and structure checks.

### Arrow Modes & Investigation Mode

The compass bar and on-screen target marker follow whichever **Arrow mode** you pick:

1. **Best next area** *(good default)*: Ranks live and remembered areas by confidence, down-weights already-visited areas, boosts Nether-linked areas, and scales down by distance (halving every 300 blocks).
2. **Old-chunk trail:** Points to the far end of the current old-chunk trail so you can follow someone's route.
3. **Strongest area:** Always points to the highest-confidence live area in range. *(The one I personally use the most.)*
4. **Nearest signal:** Points to the closest live signal (handy when sweeping a single cave or base interior).
5. **Nearest undiscovered portal:** Points to the closest lit Nether portal you haven't walked up to yet.
6. **Nearest remembered area:** Guides you back to saved high-confidence areas from earlier.
7. **Last world event:** Points to the most recent global Wither spawn, End portal activation, or Ender Dragon kill.

**Investigation Mode** locks the arrow onto the area you are looking at (or one clicked in Summary / Chunk Map) so new pings don't pull your compass away while you dig down to check it. Toggle it again to unlock.

### Hunting Workflows

#### 1. Long-Range Exploring (Elytra / Horse / Boat)
- Leave **Scan ahead when fast** (`scanahead`) **ON**. Above ~12 blocks/s, Trace Scout prioritizes chunks 3 seconds ahead of you and skips deep scans behind you.
- Turn on the **HUD Chunk Map** (`X` -> HUD chunk map) or press **`M`** now and then to spot **orange lines of old chunks cutting through blue new terrain**.
- Switch Arrow Mode to **Old-chunk trail** to follow the line, then switch to **Best next area** or **Strongest area** once strong pings show up.
- Keep **Remember chunk ages** (`chunkmemory`) **ON** so your map persists across sessions. Chunks you generated yourself stay blue so you don't end up following your own old tracks.

#### 2. Checking Out a Suspected Base
- Lock onto it with **Investigation Mode** as you get close.
- Press **`N`** (**Terrain Delta**) to show green boxes on the chunk map where terrain differs from natural contours.
- Watch the HUD and Activity tab for live signals that someone is there right now:
  - **Storage/workstations in use** (`inuse`: chest lids opening, anvils/grindstones/jukeboxes used)
  - **Active mining** (`breaking`: exact block-crack attribution)
  - **Chunk activity heat** (`chunkactivity`: chunks with rapid block edits)
  - **Sound locator** (`sounds`: recent player/block sounds inside the area)
  - **Logout spots** (`logoutspots`: where another player vanished after being seen for at least 3s)
- Run `/tracescout players` to list every loaded player (distance, direction, Y, gear) plus the last 10 seen in this dimension. *(Keep in mind that `/tracescout` is client-side, though any typo missing the leading `/` would send to chat.)*
- If you find a Nether portal or Nether base, Trace Scout saves it to **Remembered Areas** and checks for a **Nether link** (`x8` in Overworld, `/8` in Nether), boosting matching areas on the other side by `1.2x`.
- **Watch a base for raids:** Open **Remembered Areas** (`X` -> Remembered areas) and click **`W`** on an area. Once its chunks are scanned, Trace Scout saves a snapshot of its signal blocks. If chests, shulkers, workstations, beds, or beacons are later added or removed there, you get an alert in chat, on the HUD, in the Summary, and in the activity log. Click `W✓` again to stop watching.

#### 3. Underground Hunting
- Strip mines (`1x2`), stair mines, shafts (`1x1` / `2x2`), and wide tunnels (`3x3`) score higher in **prime mining bands** (`1.5x` in Overworld `Y -63..16` for diamonds, Nether `Y 8..22` for ancient debris).
- Three extra deep-scan checks catch hidden digging:
  - **Refilled tunnels (`backfill`):** Straight horizontal runs of stone (8+ blocks) inside deep deepslate sections (`Y <= -8`).
  - **Mined-out areas (`oregap`):** Deep chunks (`Y <= 150`) with 200+ stone/deepslate blocks and zero remaining deep ore.
  - **Ghost caves (`ghostcave`):** Mobs rendered inside solid stone.

### Cutting Noise & Training the Mod

1. **Mark areas after you check them:**
   - Real base -> press **Mark real base** or `/tracescout mark real`. Boosts weights for those signal types (up to `2.0x`), stars the area, and tags it as Base.
   - False alarm -> press **Mark false alarm** or `/tracescout mark false`. Lowers those signal types (down to `0.3x`) and mutes the spot.
   - Review or reset learned values with `/tracescout learn list` and `/tracescout learn reset`.
2. **Auto-Mute for your own base:** Standing near an area for 3 straight minutes (`autoMuteSeconds = 180`) mutes it automatically. Leaving for more than 15 seconds resets the timer so visiting another base won't mute it by mistake.
3. **Quiet Zones for hubs and spawn:** `/tracescout quiet add spawn 128` (or search "quiet" in settings) hides the HUD inside that radius. The built-in **Spawn filter** also ignores signs, banners, frames, and named mobs within 96 blocks of world spawn.
4. **Seed Mode when the seed is public:** `/tracescout seed <seed>` removes almost all structure false positives (villages far from bells, desert temples, igloos, witch huts, shipwrecks).
5. **Turn off tools you don't use:** Every detector has its own switch in **All settings -> Tools** (or `/tracescout tool <id> off`). Off tools skip their scan work completely.
6. **Share your tuning:** Once your weights and tools feel right, use **Weights -> Copy pack** to copy a `TS7:...` string, or **Import pack** to load someone else's.

### Performance Settings

Trace Scout tries to stay stutter-free (`2.0 ms/tick` default scan budget, automatically scaling down if FPS dips below `40` under **Keep FPS above**). You can tune it further:
- **Low-cost mode (`X` -> Low-cost mode or `/tracescout tool lowcost`):** Turns off the heaviest deep-scan and mob-grouping tools (*lit areas, crops, built blocks, backfill, ore gap, sounds, terrain delta, ice highways, copper age, stairs, shafts, wide tunnels, villagers, pens, pets, vehicles, ghost caves, drop trails, presence, structure shapes*) while keeping core blocks, signs, portals, strip mines, chunk tracing, and packet hooks on.
- **Fast section reads (Performance -> Fast section reads):** On by default. Reads blocks straight out of Minecraft's packed bit-storage instead of calling `getBlockState()` 4,096 times per section, with automatic fallback if unsupported. The Performance page shows a live `working` status.
- **Off-thread deep scans (Performance -> Off-thread deep scans):** On by default. Runs the heavy deep pass (shapes, backfill, ore gaps, crops, ice highways, templates) on a background thread and folds results back on the next tick so it doesn't eat render-thread time.
- **Performance HUD box:** Turn on in **Display -> Performance box** to watch FPS, `ms/tick`, average fast/deep chunk scan times, chunks/sec, and hidden-structure counts.
- **Scan radius & budget:** Lower `radiusChunks` (default `8`) or `scanBudgetMs` (default `2.0 ms`) on weaker CPUs, or bump them up on fast machines.

### Command Reference

All commands are client-side (never sent to the server) under `/tracescout`:

| Command | Description |
|---|---|
| `/tracescout status` | Prints current state, scan stats, and active target summary. |
| `/tracescout why` | Explains the exact scoring, weights, multipliers, and structure checks for the area you're looking at. |
| `/tracescout map` | Opens the full-screen Chunk Map. |
| `/tracescout players` | Lists loaded players (coords, distance, direction, Y, gear) plus the last 10 seen in this dimension. |
| `/tracescout mark real / false` | Marks the area you're looking at as a real base or false alarm. |
| `/tracescout learn list / reset` | Shows or clears per-server learned signal multipliers. |
| `/tracescout seed [<seed> / clear]` | Checks Seed Mode status, sets the server's seed, or clears it. |
| `/tracescout events` | Lists recent global world events (Withers, End portals, Dragon kills). |
| `/tracescout chunks forget` | Clears saved chunk ages for the current server and dimension. |
| `/tracescout portal reset` | Forgets which Nether portals you have already visited. |
| `/tracescout tool list` | Lists every tool ID and whether it is on or off. |
| `/tracescout tool <id> [on / off]` | Flips or sets a specific tool (e.g. `/tracescout tool backfill off`). |
| `/tracescout tool allon / alloff / lowcost / defaults` | Bulk-switches detection tools. |
| `/tracescout weight list / reset` | Lists all signal weights or resets them to defaults. |
| `/tracescout weight <id> <points>` | Edits points for any block, mob, or `tracescout:*` signal (e.g. `warden 3`, `"modid:block" 4`; `0` disables). |
| `/tracescout radius <1..64>` | Sets scan radius in chunks. |
| `/tracescout threshold <0..100>` | Sets minimum confidence % to show an area. |
| `/tracescout rescan <2..600>` | Sets fast rescan interval in seconds. |
| `/tracescout budget <0.5..20.0>` | Sets scan time budget per tick in milliseconds. |
| `/tracescout quiet add <name> [radius] / remove <name> / list` | Manages Quiet Zones at your current position. |
| `/tracescout goto` / `/tracescout stop` | Walks to the arrow target with Baritone / stops Baritone. |
| `/tracescout mouse` | Toggles debug readout for mouse-drag detection on the Chunk Map. |

### Integrations & Saved Files

#### Integrations
- **JourneyMap:** When JourneyMap is installed, the optional plugin (`src/journeymap`) adds live waypoints into a `"Trace Scout"` group (yellow = strong areas, orange = stashes, red = world events, cyan = manually sent leads). Automatic waypoints are temporary; manual ones stay. Without the plugin, Trace Scout falls back to clickable client-only chat links.
- **Xaero's Minimap:** Off by default (`tool xaero`). Reflection-based waypoint export.
- **Baritone:** Off by default and never saved across sessions (`tool follow` / `/tracescout goto`). Uses reflection against Baritone's public API and stops automatically on strong areas (`followstop`), lost trail (30s), dimension change, disconnect, or Panic. *Only use on servers where automated movement is allowed.*

#### Files Saved on Disk
Files are written off the game thread by a single background thread (`Saver`) using atomic temp-file swaps:
- `config/tracescout.json` - Main settings, weights, friends, watch list, quiet zones, and world seeds.
- `config/tracescout/profile-<server>.json` - Per-server settings (when per-server profiles are on).
- `config/tracescout/areas-<server>.json` - Remembered strong areas, raid-watch snapshots, and map banners.
- `config/tracescout/mutes-<server>.json` - Muted spots (manual and auto-muted).
- `config/tracescout/learn-<server>.json` - Learned per-signal-type multipliers (`0.3x` to `2.0x`).
- `config/tracescout/chunkages-<server>-<dimension>.json` - Saved chunk-age tiles (1 KB per 32x32 chunks).
- `config/tracescout/logs/` - Placement, activity, and join/leave logs.
- `config/tracescout/exports/` - Exported remembered areas (`.csv` / `.txt`) and chunk-map PNGs (`map-<timestamp>.png`).

---

## 4. How It Works Under the Hood

This section covers how Trace Scout is put together internally if you're curious why it behaves a certain way or want to read the code.

### Architecture

`Tracker` acts as a facade over focused collaborator classes around a single replaceable `TrackerState` container:

```mermaid
flowchart LR
    P["ClientPacketListenerMixin (7 packets)"] --> BE["BlockEvents"]
    BE --> T["Tracker (Facade)"]
    Tick["Client Tick"] --> T

    T --> CS["ChunkScanner (Fast & Deep Passes)"]
    T --> ES["EntityScanner (Mobs, Players, Logouts)"]
    T --> MB["MapBannerTracker (Framed/Held Maps)"]
    T --> WE["WorldEventTracker (Wither/Dragon/End Portal)"]
    T --> PC["PersistenceController (Ages & Learning)"]

    CS --> ST["TrackerState (Per-Dimension Data)"]
    ES --> ST
    BE --> CA["ChunkAges & ChunkActivity"]

    ST --> CE["ClusterEngine (Zones, Scoring, Pings)"]
    CA --> CE
    SM["SeedMode & TemplateMatches"] --> CE

    CE --> UI["HUD, Chunk Map, Summary, Waypoints"]
```

#### Why `TrackerState` exists
All per-dimension mutable state (chunk maps, scan queues, entity signals, clusters, structure zones, Nether links, sound buffer, caches) lives inside one `TrackerState` object. When you change dimensions or disconnect, `Tracker.reset()` swaps in a fresh `TrackerState` so nothing leaks across worlds.

---

### Two-Pass Chunk Scanning

Scanning every block of every loaded chunk every tick would kill FPS. `ChunkScanner` keeps it cheap in three ways:

1. **Due-Set Queue:** Instead of sweeping the whole scan square over and over, `ChunkScanner` tracks which chunks are actually due:
   - Newly loaded or server-resent chunks queue immediately.
   - When the packet hook sees a block change, it stamps `changedAt` and marks `deepDirty = true`, queuing a fast rescan after 5s and a deep rescan after a quarter of the deep interval. Active farms don't thrash the scanner, and new digging still shows up quickly.
   - Crossing a chunk border only queues the newly entered row or column (teleports queue the whole square).
   - Above ~12 blocks/s (`scanAhead`), due chunks sort by distance to your predicted position 3 seconds ahead, and deep scans behind you are skipped.

2. **Fast Pass vs. Deep Pass:**
   - **Fast Pass** (cheap, runs first): Weighted blocks (chests, workstations, redstone, beds, rails, lights, obsidian above `obsidianMinY`), signs (keywords and player names), lit Nether portals, and fast structure markers.
   - **Deep Pass** (heavier, runs less often, off-thread by default): Shape detection (`ShapeSolver` for 1x2 strip mines, diagonal stairs, 1x1/2x2 shafts, 3x3 wide tunnels across chunk borders), lit-cave checks, built-block clusters, mature crop farms, ice highways, Nether roof blocks, refilled tunnels (`backfill`), mined-out ore gaps (`oregap`), deep structure markers, and structure template matching.

3. **Per-Tick Budget & FPS Floor:** Before each chunk scan, `ChunkScanner` checks how much of `scanBudgetMs` (default `2.0 ms`) is left. If FPS drops below `fpsFloor` (`40`), the budget scales down automatically.

---

### Packet Hooks

`ClientPacketListenerMixin` injects at `@At("TAIL")` with `require = 0` on 7 vanilla clientbound packet handlers:

| Hooked Handler | What Trace Scout Reads |
|---|---|
| `handleBlockUpdate` | Single block change -> instant placement/removal diff, chunk activity heat, marks chunk dirty, checks liquid flow for chunk age. |
| `handleChunkBlocksUpdate` | Multi-block section update -> same as above in batch. |
| `handleLevelChunkWithLight` | Full chunk arrival -> records arrival tick, checks initial flowing liquid and section palettes for `ChunkAges`, queues scan. |
| `handleLevelEvent` | Global events (Wither spawn `1023`, Ender Dragon death `1028`, End portal activation `1038`) and End portal frame eye placements. |
| `handleBlockEvent` | Container lid animations (chests, barrels, ender chests, shulkers) -> `storage_in_use` live activity. |
| `handleBlockDestruction` | Mining crack progress + breaker entity ID -> exact attribution for removals and `mining_now` live activity. |
| `handleSoundEvent` | World sounds (`PLAYERS`, `BLOCKS`, `HOSTILE`, `NEUTRAL`) -> feeds the 10-second `SoundLocator` bonus and Logs screen. |

**Why `@At("TAIL")` + `require = 0`?**
- Vanilla handlers run on Netty's thread first, enqueue onto the main thread, and return early. Injecting at `TAIL` means Trace Scout only runs once, on the main thread, after the world state has updated.
- `require = 0` means if a future Minecraft update renames a handler, that hook disables cleanly instead of crashing, and Trace Scout falls back to periodic scanning.

---

### New-Chunk & Old-Chunk Tracing

`ChunkAges` decides whether a chunk was **just generated (`NEW`)** or **loaded before (`OLD`)** using two vanilla generation clues:

#### 1. Liquid-Flow Physics (Primary)
World generation only places still water and lava (`level = 0`). Liquids start flowing the first time a chunk gets ticked:
- **Already flowing on arrival -> `OLD`** (someone loaded and ticked it before you).
- **Starts flowing within 30s of arrival -> `NEW`** (the server just generated and ticked it for the first time).
- Fluid changes within 16 blocks of a visible player are ignored so bucket pours don't fake verdicts.

#### 2. Section Palette Order (Secondary, for Dry Chunks)
Each 16x16x16 `LevelChunkSection` arrives with a `PalettedContainer` listing its unique block states:
- In a **freshly generated** section, Minecraft starts from all air and appends states as terrain is placed, so index 0 in the palette is `air` even when corner `(0, 0, 0)` is solid stone.
- When a section is **saved and reloaded later**, Minecraft rebuilds the palette in positional scan order starting at `(0, 0, 0)`, so index 0 is the solid corner block instead of air.
- Past `MAX_LINEAR_PALETTE = 16` distinct states, Minecraft switches to a hash map and rebuilds in scan order anyway, so only sections with `2..16` states and a solid corner vote (`+1 NEW` if index 0 is air, `-1 OLD` otherwise).
- A chunk takes a palette verdict only on a **4:1 majority with at least 2 votes**.
- **Anti-xray self-check:** When both liquid and palette judge the same chunk, `ChunkAges` tracks agreements vs. disagreements. If disagreements reach `8+` and outnumber agreements `3:1`, palette aging turns itself off for that dimension and clears palette-only verdicts.

#### First Verdict Sticks & Trail Finding
A chunk you generate yourself will look `OLD` the next time you fly back through it. To keep your own flights from making fake trails, each chunk keeps its first verdict permanently (stored as 1 byte/chunk inside `32x32` = `1 KB` tiles, capped at 4,096 tiles / ~4 MB).

`ChunkAges.findTrail()` runs BFS over connected `OLD` chunks surrounded by `NEW` terrain (`trailMinChunks = 20` by default). If the shape is elongated rather than a round blob, it reports an **Old-chunk trail** and picks the endpoint farthest from you (or in your direction of travel).

---

### Natural Structure Filtering

Telling a player base apart from a village, trial chamber, mineshaft, ancient city, bastion, jungle temple, or ruined portal (while still catching a real base built *inside* one) uses three layers:

#### Layer 1: Seed Mode (`SeedMode` & `SeedStructures`)
With a known seed (or in single-player), Trace Scout reads Minecraft's structure placement rules (spacing, separation, salt, biome tags) from the game JAR (with bundled `worldgen.json` fallback) and computes where structures can start around loaded chunks:
- Starts in loaded chunks are checked against actual received biomes (including 3x3 biome sampling for ancient cities, trial chambers, and bastions).
- **Self-check:** If 3+ unique structure blocks (like trial spawners, bells, or reinforced deepslate) appear with no matching seed start, Trace Scout detects the seed mismatch (e.g. custom Paper structure seeds) and disables Seed Mode automatically.

#### Layer 2: Structure Templates (`TemplateIndex` & `TemplateDiff`)
Trace Scout bundles fingerprints extracted from Minecraft's `.nbt` structure templates (**645 templates** on 26.3, **463** on 26.2):
- When a scan spots an anchor block (bell, copper bulb, straw bed, etc.), it checks candidate templates across all 4 rotations within a tight time budget, verifying both solid blocks and interior air.
- Inside a matched piece, the template's own beds, chests, furnaces, and lights are dropped completely; anything added by a player counts at 100%; missing template beds, chests, or workstations emit a `tracescout:structure_changed` (`0.6 pts`) signal.

#### Layer 3: 3-Tier Evidence & Structure Zones (`Structures`, `StructureZones`, `MarkerReach`)
For structures without seed or template matches (strongholds, dungeons, mineshafts, jungle temples, or unknown-seed servers):
- Evidence blocks have three tiers:
  1. **Unique blocks & mobs** (trial spawners, vaults, spawners, reinforced deepslate, shulkers, guardians, blazes, piglin brutes, loot minecarts) prove a structure on their own.
  2. **Signature blocks** (sculk, cobwebs, gilded blackstone, bells, copper bulbs, placed tripwire) add `1.0` unit each.
  3. **Common building blocks** (planks, fences, rails, tuff bricks, nether bricks, mossy cobblestone) add `0.25` units and can never prove a structure alone (except bulk-proven structures like end cities, fortresses, and bastions).
- Marker chunks within 2 chunks link into a **Structure Zone**, gated by dimension and Y-height so a deep mineshaft won't hide a surface base. Common-block chains stop at chunks with strong player builds.

---

### Clustering & Scoring Math

`ClusterEngine.rebuild()` turns raw signals into ranked areas in six steps:

1. **Condensation:** Above 6,000 raw signals in range, signals of the same type inside a small cell are summed into one point so grouping stays fast.
2. **Spatial Clustering:** Signals within `clusterRadius = 24` blocks group into clusters; nearby clusters within `areaMergeRadius = 40` blocks (or in the same structure zone) merge.
3. **Per-Type Capping, Learning & Structure Suppression:** Each signal type is multiplied by its learned factor (`0.3` to `2.0`), capped at `typeCap` (default `25`, with `builtCap = 10`, `litCap = 12`), and if inside a recognized structure (for natural signal types), scaled by `suppressionStrength` (default `0.10`) with the whole natural contribution capped at `typeCap * suppressionStrength`. Natural types do not count toward variety.
4. **Variety Bonus:** Diverse bases score higher than piles of one block. With `k` strong player-made signal types (`>= 1.0` pts):
```
variety = 1 + min(1.0, 0.25 * (max(1, k) - 1))
// 1 type = 1.0x, 2 = 1.25x, 3 = 1.5x, 4 = 1.75x, 5+ = 2.0x
```
5. **Activity Bonuses:** Chunk activity heat adds `+0.3 * maxHeat` (decays over ~300s); fresh player/block/mob sounds within 10s add `+0.5 * soundWeight`.
6. **Context Multipliers & Confidence %:**
```
effective  = (capped * variety + heatBonus + soundBonus) * dimMult * linkMult * chunkAgeMult
confidence = min(100, round(100 * effective / pointsFor100))
```
- **Dimension (`dimMult`):** Overworld `1.0x`, Nether `1.25x`, End main island (`<=160` blocks) `0.6x`, Outer End (`>1,000` blocks) `1.75x`.
- **Nether link (`linkMult`):** `1.2x` near a remembered area from the other dimension.
- **Chunk age (`chunkAgeMult`):** `0.25x` in a `NEW` chunk; `1.25x` in an `OLD` chunk surrounded by `NEW` land.
- Defaults: `pointsFor100 = 60`, `confidenceThreshold = 40%`, `pingConfidence = 80%`, `memoryMinConfidence = 70%`.

---

### Entities, Map Banners & Terrain Delta

- **Entity Scanning (`EntityScanner`):** Runs every 10 ticks over loaded entities. Detects villager halls (4+ villagers), iron golems, livestock pens (7+ farm animals), tamed pets, leashed/named mobs, parked boats/minecarts, item frames and framed maps, player projectiles (bobbers, pearls, fireworks, primed TNT, arrows, tridents), and ghost caves.
  - **Logout spots:** Tracks players seen for at least 3s; if they vanish, waits through a 5s tab-list grace window to avoid chunk-unload or teleport false positives, then logs a `tracescout:logout_spot` (`2.0 pts`).
  - **Presence:** Optional alert (`off` by default) giving the 16-point compass direction a player entered your radius from.
- **Map Banners (`MapBannerTracker`):** Vanilla maps align to a fixed power-of-two grid (`128 * 2^scale`) and show the item frame (or holder) position. Anchoring that pixel to the known world position solves each banner's X/Z within ~1 to 4 blocks and saves it to Remembered Areas.
- **Terrain Delta (`TerrainDelta`):** On-demand (`N`) scanner that checks 2 to 4 deterministic probe offsets (`+/-14 X/Z`, `+/-4 Y`) around each active area, clusters terrain deviations, and caches results for 60s (or until you move >150 blocks).

---

### Performance Notes (7.0.0)

- **Primitive maps (fastutil):** `ChunkAges`, `TrackerState`, `ChunkScanner`, and `EntityScanner` use `Long2ObjectOpenHashMap`, `LongOpenHashSet`, and `Int2BooleanOpenHashMap` instead of boxed Java maps.
- **Direct section & palette reads (`SectionReader` + `PaletteReader`):** Reads `PalettedContainer` bit storage via cached field handles and public `Palette`/`SimpleBitStorage` APIs (no 4,096 `getBlockState()` calls per section), with `View.detach()` handing immutable copies to the worker thread.
- **Off-thread deep scans (`DeepScanWorker`):** Main thread copies a small immutable `ChunkSnapshot` (detached section views + classified neighbor border) and submits it to a single daemon thread with a bounded queue (`8`). Completed `DeepResult`s fold back on the next tick, dropping stale generations.
- **GPU chunk map texture (`ChunkMapTexture`):** Bakes the HUD chunk map's static layer (unknown checker, chunk-age runs, gap lines, round rim) into a `DynamicTexture`, redrawing only when chunk ages, player chunk, or map settings change, and drawing in one `blit` call per frame.
- **Hot-loop reuse:** `ChunkScanner` uses a single `IdentityHashMap<Block, BlockMeta>` plus a 2-slot miss cache, palette-level block classification, and reused scratch arrays so scanning allocates very little garbage.

---

### Limitations

- **View-distance bound:** Trace Scout can only see chunks, entities, and sounds the server sends to your client.
- **No ownership metadata:** Minecraft does not tell clients who placed a block or when. Attribution is exact only when a block-crack packet names a visible player; otherwise it guesses the nearest other player.
- **Server plugins & pre-gen:**
  - Pre-generated worlds (like Chunky) appear `OLD` everywhere; Trace Scout detects and reports this instead of guessing.
  - Anti-xray plugins that scramble palettes trigger the self-check and disable palette aging automatically.
  - Vanish plugins and hidden-entity servers stay hidden.
- **Plain builds & decoys:** A bare dirt or stone box with no storage, lights, signs, farms, or workstations leaves almost no signal, while a single planted chest can be a decoy. Combine chunk age, shapes, live activity, and terrain delta before making a long trip.
