# Changelog

## 7.0.0 (v7 rewrite)
- **Multi-version build:** one branch now builds both supported Minecraft versions — `./gradlew -Pmc=26.2` and
  `-Pmc=26.3` produce `tracescout-7.0.0+26.2.jar` and `tracescout-7.0.0+26.3.jar` (`build-all.sh` runs both).
  Version differences are handled by a small per-version `McCompat` adapter and per-version bundled
  `worldgen.json` / `templates.json.gz` resources.
- **Code cleanup (behavior-preserving):** `ChunkScanner` split into `BlockTables` + `DeepHeuristics`; HUD summary
  formatting moved out of `Tracker` into `HudSummary`; config file I/O and migration moved out of `Config` into
  `ConfigStore` (dead legacy fields removed; `ConfigMigrationTest` proves an old v6 `tracescout.json` still loads
  with friends, weights, seeds, and `sightingMinDistance` intact).
- **Performance:**
  - Boxed `Long`/`Integer`/`Boolean` maps in `ChunkAges`, `TrackerState`, `ChunkScanner`, and `EntityScanner` replaced
    with fastutil primitive maps.
  - `SectionReader` reads section blocks straight from packed bit storage via cached field handles (no re-encoding,
    no 4,096 `getBlockState()` calls) and `PaletteReader` uses the public palette API; **fast section reads are now
    ON by default** (the Performance page shows a live `working` status).
  - Heavy deep scans run off-thread on a single daemon `DeepScanWorker` (bounded queue) whose results are folded
    back on the next tick, discarding stale generations; **off-thread deep scans are ON by default** (toggle under
    Performance).
  - The HUD chunk map's static layer is baked into a GPU `DynamicTexture` and drawn with a single blit per frame
    instead of hundreds of fills.
- **Menus & HUD:**
  - Settings screen: continuous sliders (confidence needed, scan radius, scan budget, keep-FPS-above, sighting min
    distance, presence radius, HUD box opacity/scale), modified settings tinted with a per-row `↺` reset button,
    and collapsible category headers.
  - In-game full guide reader: scrollable `GUIDE.md` with a clickable table-of-contents sidebar and a save-to-disk
    button, reachable from the help screen and from **System** settings.
  - Chunk map (`M`): `Go to X, Z` input box, shift-drag distance ruler (block distance, chunk distance, compass
    angle, and matching Nether/Overworld coordinates), and a `Save PNG` button exporting the visible map to
    `config/tracescout/exports/`.
  - HUD: optional **confidence badge** (green→red bar at the start of each area line, toggle under Display) and a
    new **3D sighting distance** toggle so a player hidden directly above or below you is not treated as adjacent.
- **New features:**
  - **Shareable settings pack:** `Copy pack` / `Import pack` on the weights screen export/import your weights,
    tools, and scoring preset as a single clipboard string; imports are validated and clamped.
  - **Raid watcher:** press `W` on a remembered area to snapshot its signal blocks; if chests, shulkers,
    workstations, beds, or beacons are later added or removed there, you get a HUD + activity-log report.
  - **Chunk map timeline:** a time-range slider (All → 10s → 6h) filters sightings, placements, logout spots, and
    world events; new **Placements** and **Logout spots** layers; faint arrows trace each player's recent path
    between consecutive sightings.

## 6.23.1 (performance optimizations)
- Allocation and GC reductions with identical detection results, scoring, and HUD output:
  - `ChunkScanner.fillGrid` classifies a section's palette once (fast section reads) instead of per-block palette lookups.
  - `ChunkScanner.scanDeep` reads the section lazily (only when a pass needs it) and fuses the rock and deep-block passes.
  - `ChunkScanner.scanBackfill` scans its line runs in place with no per-run array allocation.
  - `ChunkScanner` keeps one `IdentityHashMap<Block, BlockMeta>` (plus cheap `any*` flags and a 2-slot miss cache) in place of
    seven separate per-block maps/sets.
  - `ChunkScanner.scanIceHighways` uses `SectionReader.View` (fast section reads) and reuses its `iceRoad` buffer.
  - `EntityScanner` reuses its scan collections, avoids double `ItemFrame` reflection, caches typed `MobMarker` entries
    (no per-scan string splitting/parsing), caches livestock `isBaby` across non-heavy scans, and stores custom mob IDs
    alongside their weights.
  - `Hud.drawBox` caches each box's on-screen rectangle and resolved scale (zero per-frame allocations) and only
    recomputes them when the window, the box's position/scale, its text size, or (for the Performance box) the map box
    above it changes.
  - `ClusterEngine.rebuild` keys per-chunk filters with a `FilterKey` record instead of a boxed list, and gathers the
    structure-zone `partsOk` check and its fingerprint in a single pass over the chunks.

## 6.23.0 (Tracker refactor)
- Decomposed `Tracker.java` (from ~4,700 lines to ~1,400 lines) into focused, single-responsibility collaborators while
  preserving `Tracker.INSTANCE`'s public API and behavior:
  - `TrackerState`: bundles all per-dimension mutable state so `Tracker.reset()` replaces it wholesale with zero risk
    of forgotten fields leaking across dimensions or servers.
  - `MapBannerTracker`: map banner scanning, deduplication, logging, and JourneyMap emission.
  - `WorldEventTracker`: global level events (wither, dragon, End portal) and End portal frame eye placements.
  - `EntityScanner`: entity/mob scanning, villager spot tracking, player presence and logout spots, ghost-cave probes,
    and unified signal hashing.
  - `PersistenceController`: chunk-ages and per-server learning persistence, lazy loading, and join/disconnect lifecycle.
  - `ChunkScanner`: block-weight and structure-marker tables, scan queue management, budgeted fast/deep chunk passes,
    shape/ice/backfill/ore-gap/crop/roof/sign scans, and chunk/block packet hooks.
  - `ClusterEngine`: signal condensing, structure zone building, seed-start filtering, cluster scoring/merging,
    centralized dimension gating (`allowStructure` / `resolveStructure`), pings, and Nether/Overworld dimension links.
- Added unit tests for `TrackerState`, `EntityScanner`, and `ClusterEngine` (verifying reset isolation, villager-spot
  hash sensitivity, Nether/End villager-hall dimension gating, and Nether ruined portal mapping).

## 6.22.3 (bugfix sweep)
- Seed mode and structure fixes: `SeedMode.noteBiomes` deduplicates starts so 3s/60s retries no longer falsely
  disable biome checks; `CAVE_BIOMES` now includes Minecraft 26.3's `minecraft:sulfur_caves`; Nether ruined portal
  seed markers no longer land on the Nether roof (`y = 128`); non-projected jigsaw structures (`ancient_city`,
  `trial_chambers`, `bastion_remnant`) now use the 3x3 biome sample grid; template matching avoids float-to-double
  widening truncation on exact threshold matches; `ShapeSolver.wideTunnels` handles chunk-crossing wide tunnels at
  `wideMinLength` 15–16; `SignalKeys` groups `chipped_anvil`/`damaged_anvil` and oxidized/waxed lightning rods; and
  `Structures` restores `hopper`/`dispenser`/`dropper` to `PLAYER_MADE` and drops dead `redstone_lamp` from `NATURAL`.
- Tracker, memory, config and session fixes: Nether/End villager halls and template pieces now check
  `Structures.allowedIn`; `refillQueue` honours `dueFast`/`dueDeep` when `onChange` is false; `villagerSpots` are
  hashed into `entityHash`; `trackPlayerLogouts` keeps vanished tab-list players through a 5s packet-ordering grace
  window instead of dropping them immediately; `hadFreshSound` ignores ambient mob sounds; `sampleLit` enforces
  `undergroundLightMaxY` per block; `onBlockUpdate` respects `CHUNK_SIGNAL_CAP`; `templates.prune` scales with
  `radiusChunks` and bumps `dataVersion`; `reset()`/`onJoin()`/`onDisconnect()`/`JOIN`/`DISCONNECT` clear all
  remaining session/dimension state (`zones`, `links`, `hiddenStructures`, `logKey`, `Sightings`, `PlayerLog`,
  `XaeroBridge`, `Perf` spikes/zone counters) and clear `walkStarted` once Baritone finishes; `AreaMemory.addEvent`
  protects events from lower-confidence overwrites and disambiguates non-ASCII single-player world keys; broken
  per-server profiles are backed up before overwrite; `Config.investigationMode` is transient; `Mutes.tickDwell` checks
  Y continuity and skips duplicate messages; `Sightings` filters expired/friend entries on read and labels elytra-only
  players accurately; `TerrainDelta.freshClusters` clears stale cache and `keyDelta` checks `detectionEnabled`;
  `ChunkAges.loadData` skips empty tiles; and `LongIntHash` guards capacity overflow and negative values.
- UI, map, command and bridge fixes: `TraceScoutMenu` compresses sidebar categories on short windows so `System` never
  hijacks `Panic: hide all`, and ignores horizontal scroll events; `LogScreen` adapts rows/spacing so `Back` stays on
  screen at common GUI scales; `SeedScreen` preserves unsaved input on resize and aligns paste/box max length;
  `ReportScreen` and `WorldMapScreen` `"Arrow"` buttons toggle investigation lock off when pressed again and report
  accurate JourneyMap direct vs chat fallback status; `WorldMapScreen` prioritizes proven structures in hover tooltips
  and clips the zoom label; `HudEditorScreen` updates drag position before drawing boxes; `Hud.drawMarker` places
  bottom-edge labels above the arrow box; `MouseProbe` trusts native SDL/GLFW release state over stale `isLeftPressed`;
  `/tracescout weight` normalizes block keys via `SignalKeys` and rejects special entities; `/tracescout stop` reports
  accurate status; `BaritoneBridge`/`XaeroBridge` catch `LinkageError`; and `MapReader.fail` disables broken readers.
- Added cross-consistency and regression unit tests for `SignalKeys`/`Structures`, `SeedMode.CAVE_BIOMES` against
  `worldgen_26.3.json`, `SeedMode.noteBiomes` retry deduplication, `SeedStructures.isJigsaw`, `LogoutSpotTest`
  grace-window ordering, `AreaMemory` non-ASCII keys and event protection, `Mutes.add` return value, `ShapeSolver`
  wide tunnels at length 15–16, `TemplateIndex` exact thresholds, and `ChunkAges.loadData` empty tiles.

## 6.22.2 (bugfix sweep)
- A sweep of correctness and UX fixes across the client: HUD double-offset, reset and opacity handling; the world
  map now lists natural areas before clusters; muted spots are Y-aware and load/clear correctly; block-event
  idleness, changedAt ordering and heat decay/purge; presence alerts drop the radius cutoff and report departures;
  pings and session areas run unconditionally with rate-limited area notices; area memory keeps "(inside" bases,
  lazy-loads, gates on the toggle and clears on disconnect; seed mode guards mid-loop corruption and biome resets;
  world events stay in-dimension and cluster in 3D; deep scan marks portals interesting and shares marker
  fingerprints; portal discoveries are dimension-scoped, leads dedup in 3D and logouts use exact names; terrain
  delta uses 64-bit accumulators; learning and chunk ages lazy-load, clear on disconnect and load on toggle; trail
  finding picks the right endpoint and structure zones only record proven stops; commands resolve namespaced
  weights, save only on real removal, clamp values and dedup friends/watch-list; preset steppers clamp around the
  current value, the search box is reused and the overview shows the strongest area; the trail follower warns once
  and stops walking on every exit path; JourneyMap/Xaero bridges reset across servers and dimensions and reports
  tag cross-dimension events; and the menus no longer save tracescout.json for pagination, tabs, labels and
  non-Config actions (including the profiles/seed title-screen guard).

## 6.22.1 (bugfix sweep)
- A sweep of correctness fixes across the client: clipboard format, JM failure feedback and selection alignment on the
  world map; bulk structures proven by raw units; gold block/crafter/tripwire hook/wet sponge no longer count as
  signature markers; underground light indexed in place and in fastIndex; sound events and the sound bonus now use
  soundWeight and trigger rebuilds; unweighted block changes nudge area rebuilds; slow signal caching respects deep
  dirty chunks; builtSet populated for terrain delta; ladder-filled shafts no longer skipped; logout spots and
  presence respect friends/tab-list/range and only record real logouts; ghost caves require LivingEntity; muted
  spots are Y-aware and cleared on join; Saver no longer busy-spins; CSV export neutralizes tabs/CR and writes
  atomically; prune() no longer wipes triedSpots globally; palette-only verdicts revert to UNKNOWN after palette
  distrust; single-value sections skip redundant reflection; outdated UI text, HelpScreen first-run rebuild and
  stealth bridges guarded.

## 6.22.0 (bugfix sweep)
- A sweep of correctness and safety fixes across the client: deep-ore and backfill detection boundaries, nether-wart
  maturity and crop scanning, player-signal classification and light blocks, terrain-delta sampling/caching, reset of
  presence/logout/ghost/activity/terrain-delta/area state on logout, blocked-zone and template-matching stability, seed
  and biome state resets, SDL/GLFW probe and stale-input handling, HUD and map screen rendering fixes, stealth-aware
  messages and panic-key guards, config migrations extracted with null-checks, chunk age/activity freshness guards,
  area-memory clearing and export safety, and LogFiles/Saver/SafeFiles hardening (synchronized, path-contained,
  IO-ordered writes with temp-file cleanup).

## 6.21.8 (terrain delta — final step of the 6.21.x series)
- Press N to see where the terrain around each detected area deviates from its natural shape. For every current
  area, a deterministic set of 2–4 sample points is seeded around its centre (offsets up to ±14 x/z, ±4 y, seeded
  from the chunk so repeated runs are stable), each is probed with a block check, and hits that fall a few blocks
  apart are clustered into delta clusters. Fresh results are drawn as small green boxes on the chunk map and as
  "[Delta]" lines on the HUD, and the action bar reports "N delta clusters". Results are cached until the next run,
  a 60 s expiry, or the player moving more than 150 blocks. New "Terrain delta" toggle on the Scanning tools page
  (on by default). This closes out the 6.21.x series (6.21.0–6.21.8) porting the Finders Keepers base-finding ideas:
  crop/farm scan, logout spots, chunk-activity heat, backfill detection, ore gap, ghost cave, sound locator,
  presence with direction, and terrain delta.

## 6.21.7 (presence)
- You can now be told when another player enters or leaves the area around you. Each visible player is checked
  against a fixed radius around you every pass; crossing in says where they came from as a 16-point compass
  direction (from you to where they were), crossing out just says they left. Someone you have not seen before is only
  recorded, so you are not told about someone who was already standing there. New "Presence" toggle on the Players
  tools page and a "Presence radius" number on the info page. Off by default: it is a QoL alert, not detection.

## 6.21.6 (sound locator)
- Sounds the server sends to everyone near them (a player hurt, a block broken, a mob) are now tracked: a fresh
  `PLAYERS` or `BLOCKS` sound inside an area within the last 10 seconds gives that area a small bonus, since it means
  someone is right there. The server's sound packet is read the moment it arrives (filtered to the player, block,
  hostile and neutral sound sources), the sound's name is looked up from its registry key, and up to 64 recent sounds
  are kept and shown on the Logs page. New "Sound locator" toggle on the Scanning tools page (on by default).

## 6.21.5 (ghost cave)
- A mob rendered inside solid rock is now read as a "ghost cave": the server sent hidden cave geometry that the client
  is showing through the wall. The entity pass checks the block at up to 32 non-player entities' feet each pass; when it
  is a solid stone-family block (stone, cobblestone, deepslate, stone bricks) TraceScout emits one `tracescout:hidden_cave`
  signal (0.5 points by default) at that spot, one per 8x8x8 cell. The signal stays while a mob is rendered in the cave
  and is forgotten once the mob moves on. New "Ghost caves" toggle on the Mobs and objects tools page (on by default).

## 6.21.4 (ore gap / mined-out areas)
- A chunk that has ore-band rock (stone and deepslate at y 150 and below) but none of the deep ore left in it is now read
  as mined out: someone dug the ores out to build a base. The deep scan counts deep ore blocks (`iron`, `copper`,
  `gold`, `diamond`, `emerald`, `redstone` and their deepslate forms) and the rock around them per chunk, and when a
  chunk has 200 or more rock blocks but zero ore it emits one `tracescout:ore_gap` signal at the rock's centroid, worth
  0.6 points. The rock count keeps it from firing on caves and air, which also have no ore. New "Mined-out areas"
  toggle on the Scanning tools page (on by default).

## 6.21.3 (backfill detection)
- Straight horizontal runs of stone eight or more blocks long, deep underground (sections whose top is at y 63 or
  below), are now read as refilled tunnels: a tunnel a player dug and then refilled with stone. The deep scan emits one
  `tracescout:backfill` signal per run, at the run's centre, worth 0.05 points per stone up to 1.0. TraceScout treats
  stone as background, so a refilled tunnel was invisible before. New "Refilled tunnels" toggle on the Scanning tools
  page (on by default). Trade-off: this is a shape heuristic, so a long natural stone ledge can also register; areas
  inside known natural structures are already down-weighted by structure suppression, which keeps most false positives
  quiet.

## 6.21.2 (chunk activity heat)
- A chunk that is being worked right now is now "hot", independent of block type: every block change in a chunk
  refreshes its heat, which decays exponentially over ~300 s and cools to nothing within a few minutes of going
  quiet. When an area is scored, the hottest of its member chunks adds up to 0.3 points, so construction with
  unweighted blocks (which the block-type signals miss) now nudges an area up. New "Chunk activity heat" toggle on
  the Chunk tracing tools page (on by default); the per-chunk counts are capped per minute and cold chunks are purged
  so the tracking cannot grow unbounded.

## 6.21.1 (logout spots)
- Where another player was last seen before vanishing is now a "logout spot": a player seen for at least 3 seconds
  who disappears leaves a signal at their last spot, a line in the area memory ("name logged out at x, y, z"), and an
  entry in a recent list capped at 50. A logout spot is a base, and it is the one player signal the old join/leave log
  could not give. New "Logout spots" toggle on the Players tools page (on by default, 2 points by default); players
  no longer seen for 5 minutes are forgotten so the tracking cannot grow unbounded.

## 6.21.0 (crop/farm scan)
- A chunk with six or more mature crop blocks (kelp, amethyst clusters, fully grown cocoa and nether wart,
  sugar cane, cactus) now emits a single "crop farm" signal at the crop centroid, worth 0.15 points per crop
  block up to 1.0. A farm is a base and was the strongest base indicator the deep scan could not see before.
  New "Crops" toggle on the Scanning tools page (on by default); switched off, the deep scan skips the crop
  blocks and a toggle change forces a rescan like the other deep-scan tools.

## 6.20.16 (fast section reads: single-block sections and big palettes fall back per section)
- The packed-bit fields were looked up on the storage class of the first section probed, but a section of one
  block type (all water in an ocean) uses a storage class without them, so the first read threw, the "not available"
  warning switched fast reads off for the session, and if the first probed section was single-valued they never
  switched on. Each section is now checked as it is read: a single-state section is resolved as one state without
  touching the bit storage, a section with more than 256 states uses the global palette and falls back to the normal
  getBlockState reads (reflecting valueFor ~29,000 times would be slower), and a storage class without the packed
  bits falls back for that section only, without switching the setting off. The setting stays off by default and
  the self-check stays.

## 6.20.15 (the natural-structure classifier experiment is removed)
- The natural-structure classifier experiment (the `mlEnabled` / `mlThreshold` settings, the `FeatureVector` /
  `MlClassifier` / `MlData` classes, the bundled placeholder model, and the `tools/` training folder) is gone. Its
  placeholder model always answered below the threshold, so it changed no area or score; the scoring loop and the
  natural-labelling block are restored to the conditions they had before it. Areas and scores are the same as before.

## 6.20.14 (the old-chunk trail is recomputed when you move or the heading changes)
- Since 6.20.2 the trail was recomputed only when the chunk ages changed, but it also depends on the player's chunk and
  on the follower's heading, so moving through already-known chunks, or the follower turning, left a stale trail. The
  trail is now recomputed in the tick (at most once a second) whenever the ages changed, the player's chunk changed, or
  the follower's heading changed.

## 6.20.13 (seed starts: the "nothing waiting" shortcut works again after a minute)
- The seed starts cache was kept only while no start anywhere was waiting on a reading, but entries for starts you have
  walked away from were never removed, so after a minute of play some old "none" was always due for its once-a-minute
  re-read and the starts were reworked every 5 seconds again. The next rework time is now worked out per start in the
  box being looked at (a "none" due in up to a minute, an unreadable biome in up to 3 seconds), and the cached answer
  is kept until then; with nothing waiting in the box it is kept as before. Starts, verdicts, the once-a-minute re-read
  of "none", and the 3-second retry of unreadable biomes are unchanged.

## 6.20.11 (a scan that throws is not retried on every refill)
- When a scan threw, the chunk stayed in the due set (it is only cleared after a successful scan), so with the block
  update hook working it was queued again on every refill and threw again, filling the log and wasting scan budget. A
  throwing scan now takes the chunk out of the due set; the chunk is scanned again the next time it is normally due
  (loaded, resent, changed, or the safety rescan).

## 6.20.10 (block changes make a chunk due for rescanning)
- Since 6.20.6 a chunk was only rescanned when it was loaded, resent, or the safety rescan was due (off by default), so
  everything the deep scan works out (tunnels, strip mines, shafts, lit caves, built blocks, structure anchors, markers)
  never updated while you stayed near a chunk. A block change in a loaded chunk now stamps the chunk as changed; the
  queue refill rescans a changed chunk once it has had time to settle (5 seconds for a fast scan, a quarter of the deep
  scan time for a deep one), so a tunnel dug next to you is detected within about a minute instead of waiting for the
  chunk to be resent. The minimum ages keep a farm's constant block updates from rescanning its chunk over and over.
  Loaded and resent chunks are still scanned right away; without the hook the old timers run unchanged.

## 6.20.9 (optional fast section reads from packed storage)
- A full-section scan used to read every one of a section's 4,096 blocks with a per-block lookup. There is now an
  optional "Fast section reads" toggle on the Performance page (off by default): when on, a section's blocks are read
  straight from its packed storage (the palette resolved once and the bit-packed indices read directly), which is a
  few times faster. It is reached by reflection, the same way the palette reading is; if it does not work on your
  Minecraft version the reader switches itself off and the scans fall back to the normal lookups, so a failure here
  never stops a scan. Same blocks read, same signals, same findings.
- Two small queue fixes: when the player names change, only the chunks that have signs are queued for a fast scan
  (instead of forcing a full refill of the whole scan square); and the safety rescan no longer queues a chunk that is
  already due, so a chunk is not scanned twice in one pass. Same scans, same findings.

## 6.20.8 (the due sets no longer overflow after a world change)
- The border-crossing add assumed the player had moved exactly one chunk. After leaving a world and
  rejoining, teleporting, or changing dimension, the stored chunk position was stale (or far away), so
  the add walked the whole distance between the old and new chunk and added a huge number of positions
  to the due sets, which crashed the game with an out-of-memory error. The cheap row/column add now
  only happens when the previous position was one chunk away; any other move adds the whole scan square
  to the due sets, the same as the periodic refill does, and the stored position is reset when a world
  is left or joined. The per-line add is also capped at one line's worth of chunks (2r+1). Same scans,
  same findings.

## 6.20.7 (the scan queue is kept by due time, not rebuilt by sweeping the whole square)
- With the block-update hook working, most chunks are not due, so rebuilding the scan queue by sweeping the whole
  scan square (every 40 ticks and on every chunk-border crossing) wasted time checking chunks that did not need a
  scan. The queue is now kept by a small set of chunks that are due (freshly loaded, resent, or safety-rescan due);
  on a border crossing only the new row and/or column are added, and the periodic refill builds the lists only
  from the due set. Same scans, same order (oldest-first then nearest for fast, nearest-first for deep, scan-ahead
  when travelling fast); the "Queue" time on the Performance page should now be much smaller.

## 6.20.6 (chunks rescan only when they change, with an optional safety rescan)
- With the block-update hook working, every change in a loaded chunk already arrives as a packet, so the timed
  rescans (quick every 30 s, deep every 4 min) mostly redid identical work: at radius 32 about 140 fast and 18 deep
  scans a second. While the hook is working a chunk is now only rescanned when the server resends it (walking away
  and back), or on the new "Safety rescan" setting on the Performance page (0 = never, 5/15/30/60 min = every so
  often). If the hook is not working the old timers run exactly as before. Same scans and same findings; standing
  still, "Chunks per second" on the Performance page should now sit close to 0.
- Known limits: sign text edits and pure light changes do not arrive as block updates, so with the safety rescan off
  they are only seen when the chunk is resent or by the safety rescan.

## 6.20.5 (the combined chunk points are kept between rebuilds)
- With more than 6000 signals the once-a-second rebuild used to combine every chunk's condensed points from scratch
  even when only a mob moved. The combined chunk part is now cached with a fingerprint of what it was built from;
  while the chunks' kept signals are unchanged the cache is reused and only the extra signals (mobs, activity, lit
  caves, changed pieces) are appended. Same areas, scores and labels; the "grouping" part of the worst slow tick
  should now be well under a millisecond while standing still.

## 6.20.4 (a chunk's signal list is updated in place on a block update)
- When a block in a chunk changed (a chest placed or broken, redstone working, a farm ticking), the chunk's whole fast
  signal list (up to 600 signals) used to be copied so one entry could be swapped. With farms or redstone nearby that
  was many copies a second. The list is now updated in place, and the position index that reports placements and
  removals is kept in step with it instead of being thrown away and rebuilt. Same placements and removals on the HUD.

## 6.20.3 (seed starts are only re-worked-out while one is waiting)
- The structure starts were re-worked-out every 5 seconds even while you stood still, only so that a start waiting on a
  biome reading (a chunk that was still settling) or a "no structure here" answer due for its once-a-minute re-check got
  looked at. Now they are only re-worked-out while one of those is actually waiting; with nothing waiting the last answer
  is kept. Same starts, verdicts and self-check; "seed starts" in the worst slow tick should now be 0.0 most of the time.

## 6.20.2 (the old-chunk trail is worked out in the tick)
- The old-chunk trail used to be re-worked-out inside the HUD text rebuild (and the mini map) whenever a second had
  passed or the chunk ages changed, so its cost landed inside a frame and showed up as 5-6 ms "HUD drawing" slow ticks.
  It is now worked out in the once-a-second tick step, only when the chunk ages actually changed, and the HUD and
  everything else just read the last result. Same trail; it can be up to one second older than before.

## 6.20.1 (chunks are stamped, not re-summed)
- The once-a-second area rebuild used to re-add the weight of every signal in every chunk (about 85,000) just to tell
  whether a chunk had changed. Each chunk now carries a stamp that the scans and the block-update hook bump when its
  signals change, along with the running weight sums of its lists, so the rebuild compares one number per chunk. Same
  areas, scores and labels; the "signals" part of the worst slow tick should now be well under a millisecond.

## 6.19.17 (plains far away is not trusted)
- Your log on 6.19.16: every start read plains, even after the chunks had settled ("now minecraft:plains"), including
  two that read dripstone caves and snowy plains in an earlier session, while F3 showed deep_dark where you stood. So
  it was not (only) reading too early: the server sends the real biomes for chunks near you and plains further off.
- A plains reading now only counts within 3 chunks of you. Further off, the spot is "not known yet" and the start
  stays possible; it is checked when you come closer. Other biomes are trusted at any distance (they cannot be the
  stand-in). The wait after a chunk loads is down to 5 seconds.

## 6.19.16 (the biome reading was too early)
- Your F3 at -15950, -34, 560 says minecraft:deep_dark, right where the mod had read plains. So the biomes your server
  sends are real, and the mod was wrong: plains is what a chunk section holds before its biomes are filled in, and the
  mod read some chunks that early, then kept that answer for the whole session. (The 6.19.10, .14 and .15 "server
  hides biomes" checks were chasing this; they stay, but should not fire on your server now.)
  - A chunk's biomes are only read once the chunk has been there for 20 seconds.
  - "No structure can start here" is read again once a minute, so one bad reading cannot stick.
  - Starts are worked out again every few seconds while you stand still, so settling chunks get checked.
  - The "seed check" log line also shows what each spot reads now.

## 6.19.15 (servers that change biomes, part 3)
- Your log on 6.19.14: still "plains" at y -27 at the ancient city starts, and the underground check did not fire.
  Checked against your seed, the server sends plains there all the way up (where the world has snowy slopes, grove and
  stony shore at the surface and the deep dark below), so underground and surface agree and look possible.
- New check that does not depend on that: an ancient city only starts in the deep dark, checked at the middle of its
  centre piece, where its reinforced deepslate frame stands. So when the mod finds that frame, the biome there must read
  as deep dark. If it reads as anything else, the server is changing biomes: seed mode stops checking biomes on that
  server (positions only), drops what it counted with them, and says so once in chat.

## 6.19.14 (servers that change some biomes)
- Your log: biomes are real on your server in some places (dripstone caves, snowy plains, matching the world exactly)
  but "plains" where the world has the deep dark, which is under every ancient city. So the server swaps some biomes
  before sending them. 6.19.10 only caught servers that send one biome everywhere.
- New check: underground, a real world only has a cave biome (deep dark, dripstone caves, lush caves) or the same
  biome as the surface above it (tested on 2,500 columns of your seed: no exceptions). Plains at y -27 under snowy
  plains cannot be real. As soon as one such column is seen, seed mode stops checking biomes on that server, drops
  the votes it counted with them, and works from the structure positions alone. The chat says so once. The real
  biomes are not worked out.

## 6.19.13 (JourneyMap plugin)
- Your build said "JourneyMap API 2.0.0-26.3 was not found", so the plugin was left out and waypoints came as chat
  locations ("Waypoint Shared"). For Minecraft 26 the API's version names swapped round: it is published as
  26.3-2.0.0 (on maven.blamejared.com), not 2.0.0-26.3. gradle.properties now asks for 26.3-2.0.0, and the build
  tries both orders (and snapshots) if the one asked for is missing.
- The plugin is now compiled on its own. If the 26.3 API ever differs enough that it does not compile, the build
  still succeeds without it (with a warning) and the plugin's entrypoint is left out, instead of the whole build
  failing or JourneyMap being pointed at a class that is not there.
- When it works, the build says "Trace Scout: JourneyMap plugin built against API 26.3-2.0.0", and the game log says
  "JourneyMap plugin ready: Trace Scout adds waypoints directly" once you join a world.

## 6.19.12 (the last once-a-second hitch)
- Your log on 6.19.11 still had "structure zones" at 6 to 8 ms in nearly every slow tick: the zones were still built
  again almost every second. Two reasons:
  - The check went chunk by chunk in the order the chunks were stored, including chunks with no structure blocks.
    Chunks loading and unloading at the edge of your view (the tracked count goes 4353, 4356, 4354...) changed it
    every time. Now only chunks with structure blocks count, and their parts are added up, so order does not matter.
  - Mobs: a pillager patrol, a warden or a pet moving a block was a change. A mob now keeps the spot it was counted
    at until it has moved more than 3 blocks. What it means for detection is the same.
- The marker sums per area (judging) now number the structures the same way every time, so they are reused more.
- Settings > Performance > "Zone rebuilds": how often the zones were worked out again and what had changed.

## 6.19.11 (the remaining hitches)
- Your log: the leftover 15 to 20 ms ticks were about half "structure zones" (around 8 ms). The zones were meant to be
  kept while nothing they are built from changed, but they were built again nearly every second:
  - Mobs moving changed the check, though the zone builder only uses which chunk and 32-block height band a mob's
    signal is in (and which chunk a villager is in). Only that goes into the check now, so a mob walking around in
    the same chunk no longer rebuilds them. The zones come out exactly the same.
  - Checking whether anything changed went through every marker and every signal in structure chunks each second.
    Each chunk's part is now worked out once per scan of that chunk.
- Nothing is skipped or approximated: the zones are built again whenever anything they use changes.

## 6.19.10 (servers that hide biomes)
- 6.19.9 read the biomes straight from the chunks, and they still said "plains" at y -27 under your ancient city. So
  it is not the mod: your server sends plains as the biome everywhere (some servers do this so the seed cannot be
  worked out from the biomes). Checked against that, every ancient city and trial chamber start was "impossible", and
  every plains village start would have been "proven".
- When the first 10 or more structure starts read show only one biome, seed mode stops checking biomes on that server
  (the chat says so once, and Settings > World seed shows "biomes hidden by this server"). Every start the seed has
  stays possible: seed mode still rules out structures where the seed has no start at all, but no longer proves one
  from the biome. Nothing is done to find out the hidden biomes.

## 6.19.9 (the real seed-mode bug)
- Your log had the answer: every structure start was checked against "minecraft:plains" at y -27, including the
  ones under ancient cities, which need the deep dark. The level's getNoiseBiome gave the game's fallback answer
  (plains, what it says for a chunk it cannot find) instead of the biome stored in the chunk. So seed mode decided
  "no ancient city can start here", ruled real ones out, and showed them as bases until its self-check turned it off.
  Biomes are now read straight from the loaded chunk's sections, the same data the chunk scan reads blocks from, and
  a chunk the client does not have counts as unknown (the start stays possible), never as plains.
- The structure positions themselves were right: checked against cubiomes for your seed, the trial chamber starts in
  chunk -1017, 5 and the ancient city in chunk -1023, 12, next to where you found them.

## 6.19.8 (why the seed "did not match")
- The seed was right; the reach was wrong. Seed mode decides whether a block can belong to a structure by how far its
  chunk is from a start the seed has. Every piece of a jigsaw structure stays within its max_distance_from_center of the
  middle of the first piece, but that middle can be a whole first piece away from the start chunk, and that was left
  out. The far side of an ancient city (up to 11 chunks from its start, not 8), a trial chamber (10, not 8), a bastion
  (9, not 6) or a village (8, not 6) counted as "no structure here": the area showed as a base, and enough of them made
  the self-check decide the seed was wrong. Reaches are now worked out from 26.3's own files: ancient city 11, trial
  chambers 10, bastion 9, village 8, camp, outpost and trail ruins 7.

## 6.19.7 (seed mode no longer acts before it is confirmed)
- Your recording: right after loading, the trial chamber and the ancient city showed as "Possible base" 100% and 89%,
  then the chat said "the seed does not match this world (3 structures where it has none)" and both became "might be a
  trial chamber / an ancient city". In single player the seed is read from the world itself, so it cannot be wrong:
  the mod put those structures somewhere else, and until the self-check gave up, it used that to rule them out.
  - Seed mode now only checks until at least 2 structures have been seen where the seed puts them (and more agree
    than disagree). Until then it neither adds nor rules out anything, and the block checks decide alone.
  - A single-player world's own seed is never switched off; while its structures do not line up it is just not used,
    and the chat says so once.
  - Each disagreement writes a "Trace Scout seed check" line to the game log: what was found where, and every start
    the seed has nearby with the biomes that were read for it. That is what is needed to find the real mistake.
  - Settings > World seed shows whether the seed is in use, waiting for confirmation, or not used here.

## 6.19.6 (the once-a-second stutter, part 2)
- Your breakdown pointed straight at it: "area rebuild 62.7 [signals 2.8, grouping 2.4, seed starts 1.1, structure
  zones 14.5, judging 41.9]" (worst: judging 249.7). Signals and grouping were fixed by 6.19.5. The rest:
  - Judging added up, for every area, the structure marker blocks around it by going through every marker in a
    288-block cube. Near an ancient city that is thousands of markers for each of a thousand or more areas. Markers
    are now kept per structure and chunk column, sorted by height with running totals: a column wholly in reach is
    added in one step, and only columns on the edge of the reach are gone through block by block (about 10x faster,
    and a test checks the sums against going through every marker). An area whose middle has not moved since the
    last rebuild, with the same markers, reuses its sums.
  - Structure zones are only built again when something they are built from changes (markers, seed starts, shape
    pieces, signals in marker chunks, villagers, mobs); otherwise the last ones are kept.
  - The reach is now exact: before, a marker at the far edge of an ancient city's 112-block reach could be missed
    depending on where the area sat in the 96-block grid.
- The spike breakdown lists "markers near areas" separately from judging.

## 6.19.5 (the once-a-second stutter)
- Your Performance page showed 85,000+ signals across 4,355 chunks. Every second the area rebuild went through all of
  them again: the structure-shape, mute and spawn checks on each one, then combining them into about 2,000 points
  before grouping. With that many, it was the 70 ms hitch once a second.
  - Each chunk's checked signals, and the same combined in 4-block cubes, are now kept until that chunk (or a
    setting, a mute or a recognised structure piece) changes. A rebuild only redoes the chunks that changed and
    joins the rest. The result is the same as before (a test checks it point for point).
  - A point alone in its cube keeps its exact position when combining (it could move by a rounding step before).
- Settings > Performance: hover over a live number that is cut off ("Slow ticks", "Worst slow tick") to read all of
  it at the bottom of the page.

## 6.19.4 (finding the once-a-second stutter)
- Your recording shows a hitch of about 40 to 65 ms exactly once a second, on the surface and underground, with the
  HUD shown or hidden. Once a second is when Trace Scout rebuilds its areas, so the spike finder now looks inside that:
  - It times the whole tick, so work it did not time before shows up as "other" (the scan queue refill is timed too).
  - The area rebuild is split into its steps: [signals, grouping, seed starts, structure zones, judging].
  - Settings > Performance > "Worst slow tick" keeps the slowest tick of the session and its breakdown. The game log
    line includes it too.
- The scan queue refill no longer runs on the same tick as the area rebuild, so the two cannot add up.

## 6.19.3 (stutter fix)
- Fixed a small, regular stutter (gone in panic mode) from the structure-shape matching added in 6.19.0:
  - Chiseled tuff and chiseled sandstone pieces counted as "tuff" and "sandstone", so every natural tuff block
    underground and every sandstone block under a desert started a shape try. The deep scan then read whole sections
    it used to skip and queued thousands of tries. Pieces now start only from blocks that never generate as terrain
    (no piece lost its starting blocks), and an older index is filtered the same way.
  - A try is spread over several ticks in small steps. Before, at least one whole try ran every tick, and a straw bed
    (which starts about 400 camp pieces) took a few milliseconds in one go.
  - A new piece is compared only with the pieces it overlaps, and each piece's bed-and-chest check is done once.
    Before, every new piece re-sorted and re-read all the pieces found so far.
- Seed mode: each structure start's height is read once, not on every rebuild while you move; a biome that cannot be
  read yet is retried after a few seconds instead of every second; and the game's methods are looked up once.
- Settings > Performance > Slow ticks: counts ticks (or HUD frames) where Trace Scout took 5 ms or more and shows
  which part took the time (scan, shapes, entities, areas, seed, zones, HUD). The game log gets a "slow tick" line
  at most every 10 seconds.

## 6.19.2
- World seed in the settings: All settings > (structure filter page) > World seed > Open. Type the seed in the box
  and press Save, or copy it and press "Paste from clipboard", or in single player "Use this world's seed". Also
  Clear, the Seed mode and "From single player" switches, and the status. It is saved for the server or world you
  are on, the same as /tracescout seed. The text box is made by reflection; if this version's box cannot be made,
  Paste still works.

## 6.19.1 (bug scan)
- Chunk map: selecting something put its Arrow, Copy and JM buttons on top of the moving buttons. A selection now
  gets its own row above the bar (with an x to clear it), and on narrow windows the moving buttons move up a row too,
  so no button covers another. The map shrinks to make room.
- Chunk map: structure names no longer print over each other ("dungeonmineshaft"); the biggest structures are named
  first and a name that would overlap is left out (the tooltip still lists everything).
- Single player: every world was "local", so all your single-player worlds shared chunk ages, remembered areas,
  mutes, what was learned from your marks, and a typed seed. A new world showed old and new chunks (and so trails)
  from other worlds. Each world now has its own ("local-<save folder>"). Remembered areas from before start over.
- Spawners only mark dungeons now. As a mineshaft, fortress and bastion marker too, every dungeon was also a
  "mineshaft", and a fortress's blaze spawner a "bastion". Mineshafts still have their cobwebs; fortresses and
  bastions their blocks and mobs. (Config updated automatically.)
- Cobwebs no longer mark abandoned camps (6.18): mineshafts are full of them, so a base in a mineshaft could be
  taken for a camp, whose beds and chests are natural. Camps are recognised by their tents' shape, or by a seed.
- Seed mode: mineshafts and trial chambers check their biome deep underground, where the deep dark (which allows
  neither) lies under mountains; checking at one height could rule out a real one. Several heights are checked now,
  and only a column that allows the structure nowhere rules it out. The self-check counts one vote per structure, not
  one per chunk with a spawner, so one misjudged trial chamber cannot switch off a right seed. Trail ruins, bastions
  and end cities reach further than was allowed for (their edges could be ruled out). A seed start alone only counts
  as evidence near the structure's middle. The single-player seed is read once per world, not every second.
- Structure shapes:
  - switching it off while anchors waited could crash the matcher; queued ones are dropped;
  - an anchor tried while part of its piece was not loaded is tried again later;
  - pieces forgotten far away are found again when you come back;
  - "added by someone" is only judged inside pieces nothing else is placed in (village houses, igloos, shipwrecks,
    ruined portals): camp tents and trial chamber rooms have small chest pieces of their own inside, some too small
    to recognise, whose chests would have counted as added;
  - "broken" is not judged in pieces that decay by design (ocean ruins, bastions, ancient cities);
  - a small piece inside a big one (trial chamber decorations) is no longer dropped as a duplicate of it;
  - switching it off forgets the pieces found.
- Tools: "Structure shapes" (off in low-cost mode) and "Seed mode" are in the tools list.

## 6.19.0 (structure shapes)
- Natural structure pieces are recognised by their exact shape: 645 pieces of Minecraft 26.3 (village houses of all five
  kinds, abandoned camp tents, trial chamber rooms, ancient city buildings, bastion units, outposts, trail and ocean
  ruins, shipwrecks, ruined portals, end cities, mansion rooms), made from the game's own templates and bundled
  (120 KB). Each piece keeps up to 40 samples: blocks that are reliably there (no terrain, plants, doors, torches, or
  blocks its random processors may change, like zombie-village decay or archaeology sand) and up to 12 spots of open
  space inside its rooms. Telltale blocks the deep scan finds start a try in all 4 turns and 2 mirror images; a try
  stops at the first few wrong blocks. A piece matches when at least 12 samples can be read, 80% agree (less for
  pieces that rot by design) and its rooms are open. Turned copies of symmetric pieces and look-alikes give way to the
  best match. Tested on the real templates: every test piece is found in every turn, with a tenth of it broken off or
  partly unloaded; 20,000 random building blocks and a solid wall of trial-chamber bricks match nothing.
- Inside a recognised piece its own beds, chests, furnaces and lights are dropped; one not in the template counts in
  full as "added to a structure"; template beds, chests and workstations that are gone count as "structure changed"
  (a visit). A recognised piece proves its structure, and a seed cannot rule it out.
- Order: seed (when given), then shapes, then the block-based detection for everything else.
- Settings: "Structure shapes" and "Pieces recognised" (with the time it takes). Chunk map tooltip names the pieces.
- Block-to-signal mapping moved to SignalKeys, shared by the scan and the templates.

## 6.18.0 (seed mode)
- Seed mode: with a world seed you already have (`/tracescout seed <seed>` per server, or your own single-player
  world's, read automatically), natural structures around the loaded chunks are placed exactly. The placement maths
  (regions, salts, triangular spread, outpost and mineshaft chance rolls, the outposts' distance from villages, the
  fortress or bastion pick) matched cubiomes, an independent implementation, on all 4,832 positions tested over 6
  seeds. Each start in a loaded chunk is checked against the biome the client received. A checked start proves its
  structure even without telltale blocks; a structure type the seed places but has no start of within reach is not
  there; starts outside loaded chunks only keep a structure possible. A self-check against trial spawners,
  reinforced deepslate and bells turns seed mode off when the seed does not match the world (a wrong seed, or a
  server with a separate structure seed). The mod never cracks or guesses a seed, and does not look for structures
  in land you have not loaded. Settings: "Seed mode", "Seed from single player", and a status line.
- Structure rules are read from the game's own files, with Minecraft 26.3's bundled (36 KB) as a fallback.
- New structure: abandoned camps (new in 26.3). Their templates hold about 300 straw beds, chests, barrels,
  campfires, crafting tables, crop patches, 666 cobwebs (mineshaft evidence before) and dirt paths (village evidence).
  They are now a structure of their own, recognised by their cobwebs and white wool tents, whose beds and chests are
  natural.
- New structure groups known with a seed: igloos (their basement's infested stone bricks read as a stronghold, whose
  natural list has no beds or brewing stands), witch huts and shipwrecks.
- Copper chests (any age) now count as chests, and filled cauldrons as cauldrons. Copper chests and golem statues no
  longer count towards copper age hints, since camps generate them already oxidised.
- Chunk map: structures placed by the seed say so in the tooltip, and ones it rules out say "the seed has none here".

## 6.17.5 (more of the desert-village kind: nature or a structure read as a player)
- Remembered areas: an area remembered before the structure it belongs to was recognised (a desert village before its
  bell loaded, a mineshaft before its cobwebs) stayed remembered at its best score forever. It is now forgotten once
  the same spot is judged part of a structure with at least 80% of the evidence it was remembered with. Starred or
  tagged areas are never forgotten, and nothing is forgotten while a real area is still next to it.
- Livestock pens: 7 animals within 8 blocks counted as a pen, but fresh plains and mushroom fields spawn herds of 4
  that overlap. Animals do not breed on their own and only about 1 in 20 spawns as a baby, so a group with 2 or more
  babies (someone is breeding them) or twice the usual size keeps full points; any other group counts half.
- Ice highways: any straight run of 6 packed or blue ice with air above counted, which the flat top of an iceberg or a
  frozen peak also has. A run now counts only when the ice is at most 5 blocks wide across it (boat highways are 1 to
  3 wide); a field of ice no longer does.
- Abandoned (zombie) villages: their zombie villagers now count as residents, like villagers, for recognising the
  village and for explaining its beds and furnaces.

## 6.17.4
- Fix: desert villages showed "Kept out of ruins (players built here)" and red X's. Their houses are cut and chiseled
  sandstone, which are also "ruins" blocks, so the ruins chain ran into the houses and took the village's own beds and
  furnaces for player builds. A signal is no longer counted as a player build when another structure within 3 chunks
  makes it by itself; villagers count as a village being there. An ender chest or a sign still counts.
- Fix: a desert village could show as a 100% area (the arrow's cyan dot) until you came close enough for its bell,
  then vanish. Desert and savanna villages have few paths and hay, and at night their villagers sleep in separate
  houses, so they never form a "villager hall". Now 2 villagers within 64 blocks (with paths or hay), or 3 without,
  are enough to recognise a village from an area that is mostly village things. A base next to a village, or a
  trading hall, still has ender chests, shulkers or signs, which keeps it a base.
- Old-chunk trail is smarter. A traveller loads a solid band of chunks as wide as their view distance; chunks
  misjudged as old are scattered one by one, and with 30 to 50% of them, chance groups of 4 to 11 showed up as
  "trails" in single player. A chunk now only counts where the land is densely old (7 of the 9 chunks around it, 8 of
  9 in noisy land), dense chunks must touch side to side, and a trail needs at least 20. In 240 simulated maps of
  scattered noise this found no trail; it found every real 5 to 9 wide trail, even through noise. Trail ends are now
  the middle of each end of the band, measured along its slant. "Trail size" setting: 20 to 120 (older saved values
  are raised to 20).
- Quick menu: the second arrow button ("Arrow: Best next area") duplicated the arrow mode button; it is now "Chunk
  tracing" on/off. The Xaero button is now a JourneyMap button (waypoints on/off); Xaero stays in All settings.

## 6.17.3
- Trackpad zoom on the full-screen chunk map. Zoom is now continuous and follows how far you scroll: each unit of
  scroll zooms 20%, around the cursor. A mouse wheel notch is one clear step; a trackpad's stream of small scrolls
  zooms smoothly instead of jumping a whole level per tiny event. The +/- buttons step 1.5x. The exact zoom is
  remembered (fullMapPpc); older saved levels still load.
- Dragging, third try: the left button is now read from the input library itself (SDL_GetMouseState, or
  glfwGetMouseButton on GLFW versions), which reports the real button state whatever screen is open, before falling
  back to MouseHandler.activeButton and isLeftPressed. A source is trusted once it has been seen reporting a press,
  so a source that never changes cannot hide one that works. The log says which source is used.
- New `/tracescout mouse`: a live readout over the chunk map listing every button source and every MouseHandler field.
  If dragging still fails, hold the left button on the map and the readout shows which value changes.
- The map's arrow buttons are always shown now, so moving the map never depends on dragging working.

## 6.17.2
- Fix: dragging the full-screen chunk map (and dragging boxes in the HUD editor) did nothing. The left button was read
  from MouseHandler.isLeftPressed, which vanilla only updates while no screen is open, so inside a screen it never
  changed. It is now read from MouseHandler.activeButton, which vanilla sets on every press and clears on release
  (its own screen dragging uses it). Clicking a spot on the map to select it was affected the same way and works too.
  If a version has no activeButton, the map and the editor show their arrow buttons instead of promising dragging.

## 6.17.1 (bug and performance pass)
- Chunk map tooltip: compact and always to the right of the cursor. The chunk and its age are one line, each
  structure is one short line ("Mineshaft · recognised · 37 ch · y -30..50 · ev 54/12"), markers are listed by name
  (their coordinates are a click away), at most 4 plus "+N more". Lines are shortened to the room on the right; only
  with less than 80 pixels there (the cursor at the screen's edge) does it open to the left.
- Performance: chunk coordinates were packed into map keys as (x << 32 | z), which Java hashes as x ^ z, so every
  chunk on a diagonal shared a hash: 4,225 chunks around you had only 128 different hashes. Lookups in the tracker's
  chunk map, the chunk ages, the structure zones and the grouping grids were 3 to 7 times slower than needed. Keys
  are now scrambled with a reversible multiply (ChunkKey); every chunk gets its own hash. Saved files are unchanged
  ("x,z" text), so nothing needs converting.
- Performance: recognising structures is about twice as fast at normal view sizes (4 ms instead of 9 at radius 8,
  16 instead of 34 at radius 16): the linking loop uses arrays and a primitive hash instead of boxed maps, signals that
  can never stop a chain (not player-made, or in a chunk without structure blocks) are dropped on arrival, and each
  structure's chunk list for the map is only made when the map asks. Checked to give identical structures on 300
  random worlds (120,000 sample points).
- Performance: the chunk map draws its markers from a list refreshed four times a second instead of rebuilding it
  (and asking for the arrow target) every frame, and speckled land no longer means tens of thousands of rectangles
  per frame: above 12,000 it draws bigger squares, and the zoom label says "(simplified)" until you zoom in.
- Fix: two signals with 0 points next to each other could give an area a NaN position (grouping divided 0 by 0).
- Fix: the background saver's flush when the game closes could return while a log write that had already left the
  queue was still being written (already in 6.15.1; noted here for the pass).

## 6.17.0
- **Structures layer** on the full-screen chunk map (on by default, switch on the left). Shows which chunks the mod
  counts as each natural structure right now, from the loaded chunks around you (the same data the structure filter
  uses), so you can see why an area is or is not called natural:
  - Recognised structures: outlined and lightly tinted in their own colour (mineshaft pale wood, village green, trial
    chamber teal, ancient city indigo...), with their name in the middle.
  - Groups of structure blocks that proved nothing (planks in a house, a few dirt paths): a faint outline, shown when
    zoomed in to 2 px per chunk or more.
  - Chunks a structure's chain stopped at because players built there: a red X.
  - Hover a chunk: the structure, whether it was recognised and why not ("only everyday blocks, like planks or
    paths"), its evidence, size in chunks and height range, and whether it was kept out of one.
  - Two structures linked into one (two mineshafts whose corridors come within two chunks of each other) show as one
    outline: that is how the mod sees them.

## 6.16.1
- Fix: a big structure became one entry placed in its middle. Every area inside one recognised structure was joined
  into a single area at the weighted middle of all of them; a mineshaft network with two shafts 100 blocks apart
  showed one area (and the arrow and screen marker) on empty ground between them. Inside a structure, areas are now
  joined by distance like everywhere else (Detection > Merge distance), only with areas of the same structure, so each
  part is listed where it is. The structure is still recognised as a whole.
- The screen marker now shows what it points at under the distance ("Possible base (waxed copper) (inside a
  mineshaft)"), so it is never an unexplained square.

## 6.16.0 (chunk map)
- **Full-screen chunk map** (key M, also Quick menu > Chunk map, Overview and Display pages, `/tracescout map`).
  - Every chunk judged in this world and dimension, not just the ones around you (up to about 4 million chunks are
    kept per server and dimension): old orange, new blue, probably new dim blue, dark where nothing is known yet.
  - Drag to move, scroll to zoom (around the cursor) from 16 pixels per chunk out to one square per 32 x 32 chunks.
    Zoomed out, a square shows whichever of old and new is more common inside it, old on a tie so trails stay visible.
    Faint lines every 512 blocks when zoomed in.
  - Layers, each switched on the left: areas (yellow weak to red sure, grey natural), remembered areas (white; gold
    when starred), map banners, world events, players seen (named when zoomed in), Nether-link spots, the old-chunk
    trail (magenta line or box, end outlined), plus the arrow target and you (an arrow the way you face).
  - Hover: chunk and block coordinates, the chunk's age, and anything there. Click: select a marker (or a chunk), then
    Arrow (lock the arrow on it), Copy, or JM (send to JourneyMap). "Centre on me", a legend, zoom buttons.
  - Squares are cached for the view plus a margin, so dragging does not rebuild them; ages that change are redrawn at
    most every second (every 5 when zoomed far out). Mouse dragging is polled like the HUD editor; where that is not
    possible, arrow buttons and "Select centre" appear instead.
  - Xaero's World Map also defaults to M: if both are installed, Controls shows the clash in red; change either key.
- **HUD chunk map** (Display page):
  - Gaps between chunks: a thin dark line at every chunk border (cells of 3 px or more), so single chunks can be
    counted. Drawn over the merged rectangles, so it costs a handful of extra fills, not one per chunk.
  - Round map: a circle instead of a square, with a rim; the arrow target is pinned to the rim in its direction.
  - Pattern where unknown: a faint checker on chunks whose age is not known yet, fixed to world positions so it does
    not shimmer as you move. "Not judged yet" no longer looks the same as empty background.
  - Trail line: the old-chunk trail drawn as a magenta line (a box around an old patch), its end outlined.

## 6.15.2
- Fix: the edges of big villages (farms by a river, houses far from the meeting point) showed as "Possible base
  (farmland) 100%". A village was only recognised with its bell in reach (80 blocks) or inside the linked chunks of
  its paths. Now an area is also a village's when village blocks are around it (paths, hay: the evidence setting),
  villagers or an iron golem are in it, and at least 70% of its points are things villages make. A base next to a
  village still has what villages never make (ender chests, shulkers, signs, frames...) and stays a base.
- Fix: a wandering trader's two llamas counted as a player's leashed mobs. Traders spawn at villages, so this added
  player points to villages. Mobs on a trader's lead are skipped.
- New: `/tracescout why` explains the area you are looking at (or the strongest one): its strongest signals, every
  structure it is inside or near with its evidence, how much of the area each one explains, and what was decided.

## 6.15.1
- Fix: a village with a mineshaft under it showed as "Possible base (farmland) (inside a mineshaft) 75%". When an
  area is inside two structures at once, the one with the most marker blocks won, and a mineshaft has far more than a
  village. Now the area belongs to the structure that explains its signals (farmland, beds and villagers are a
  village's; rails in a tunnel are a mineshaft's), and only on a tie to the bigger one. The same rule picks between
  structures found near an area that is not inside a recognised one.
- Fix: villages showed as "Dropped item 41%" where nobody had dropped anything. Every item on the ground counted,
  including what animals and villagers drop by themselves: chickens' eggs, armadillo and turtle scutes, the crops and
  bread farmer villagers harvest and throw to each other, and the loot of zombies and skeletons burning at dawn. These
  are now ignored everywhere (list `ignoredDrops` in the config, editable), and inside a village any drop counts as
  the village's own (at "Natural signals kept").
- Fix: the background saver's flush when the game closes could return while a log write that had already left the
  queue was still being written.

## 6.15.0 (map banners)
- **Map banners** (tool `mapbanners`, on by default). Banners that players marked on a map (by clicking a banner with
  it) are read off maps hanging in item frames near you, and off a map in your hand, and become remembered areas
  ("Map banner "Stash" (±4, height unknown)"), pinged and sent to JourneyMap. Map rooms often mark a whole network of
  bases and stashes.
- How the position is found, without guessing: your game is never told where a map is, but its markers are placed
  relative to its centre, and the green marker of the frame it hangs in (or your own marker when you hold it) is at a
  spot the game knows exactly. That gives the centre to within half a map pixel, and since vanilla maps sit on a fixed
  grid it snaps to the exact centre. Banners then come out within about a quarter of a map pixel: about a block on a
  1:1 map, 4 blocks on the most zoomed-out one. Maps have no height, so the area is saved at the map room's height and
  says so. A map with no such marker (its frame is outside the area it shows), or whose markers fit no grid (a plugin
  map, a map of another dimension) is skipped and counted on the Display page ("Map banners found").
- Banners inside a muted spot (your own base, once muted) are left out. Treasure-map X marks and explorer-map targets
  are not banners and are ignored.
- The map is read from your game's own copy of it (filled in by the map packets so it can be drawn), by reflection like
  sign text, so a renamed method on a future version turns this one feature off with a warning instead of failing.

## 6.14.0 (activity from packets)
Two more packet hooks, and more use of one that was already there. All of them only read packets the server already
sends to every player near the spot so their game can show it; nothing is ever sent, and nothing the server hides
is recovered (see "Activity from packets" in the README for the exact line).
- **Storage and workstations in use** (tool `inuse`). A chest, trapped chest, ender chest or shulker box lid opening
  (block event), a barrel opening (block state), and an anvil, grindstone, smithing table, lectern page, jukebox,
  finished brew or waxed/scraped copper (level events) near you. Each one adds a short-lived signal at that exact spot
  ("Storage in use" 3 points, "Workstation used" 2.5), credited to the player standing at it, and a line on the HUD,
  in the summary's Activity tab and in `logs/activity-<server>.log`. Your own use is ignored, and so is anything a
  friend does. A chest opened with nobody in sight (for example by a copper golem) still counts, as "nobody in sight".
  Pistons, bells and note blocks are left out: redstone runs whenever a chunk is loaded, so it says nothing about a
  person being there.
- **Who is mining** (tool `breaking`). The crack on a block someone is breaking comes with the breaker's id. When a
  signal block then disappears, the removal is credited to that player exactly ("removed by Steve") instead of
  "removed near" whoever stood closest, and active mining adds a small live signal (1 point). Only players your game
  already shows are named; an id it does not know (out of sight, or hidden by the server) is ignored, not guessed.
  Zombies breaking doors are skipped.
- **Stronghold portals**: an Eye of Ender placed in an End portal frame near you (by someone else) is recorded like a
  world event, remembered as "Stronghold portal (eye placed)", pinged and sent to JourneyMap. One entry per portal room.
- Activity signals fade after the signal time (2 minutes by default), never stop a structure chain, and inside a
  natural structure a chest being opened counts at "Natural signals kept" (people loot dungeons too), while a
  workstation being used keeps full value.
- Performance page: "Activity hooks" shows whether the new hooks work on your version. Their getters are found by
  reflection once, so a renamed getter in a future Minecraft update turns that one feature off instead of failing.

## 6.13.5
- Fix: structures were judged by their whole height range, not the height where an area is. A mineshaft that climbs
  from y -30 to y 50 somewhere else claimed a surface base at y 64 right above its deep end: the base's chests counted
  10%, it was merged into the mineshaft's entry, and a remembered stash there could be forgotten as "natural". An area
  now belongs to a structure only if it is near that structure's markers in its own chunk (or the chunks right around).
  The clean-up of remembered areas also checks height now, not only distance across.
- Fix: a structure could grow into a player's town through everyday blocks. Mineshafts are made of oak planks, fences
  and rails, and so are many towns, so the chunk-by-chunk link could walk from a mineshaft into a town next to it and
  call the whole town part of the mineshaft. A chunk with only everyday blocks where players have built (2 or more
  points of lasting player-made signals in that chunk and height band: a bed, a furnace and a crafting table, a sign
  and an ender chest...) is no longer linked in by those blocks, and does not pass the link on. Corridors link as
  before: drops and XP from mining never stop a chain, a structure's own things (a village's beds) never do, a chunk
  with real structure evidence (a cobweb, a spawner) links as before, and since links reach two chunks, one corridor
  chunk where someone left a furnace does not break a mineshaft. Detection page: "Kept out of structures".
- Fix: with more than 6000 signals loaded (big render distance, towns, spawn), the weakest were cut. Lots of signals
  weigh exactly the same (crafting tables, farmland, rails: 1 point), so the cut fell among them, and which chunks lost
  theirs depended on hash order; a farm or a rail-only area could vanish completely. Now signals of one type in one
  small cube (4 blocks, growing up to the grouping radius only as far as needed) are combined into one point carrying
  their total, so every area keeps every type's full total. Up to 6000 signals nothing changes. With realistic layouts
  the cost is about the same as before up to about 80,000 signals; at 200,000 it is about 10 ms more per rebuild.
  Performance page: "Grouped as".
- All saving now happens off the game thread: settings, remembered areas, muted spots, learned points and logs join the
  chunk ages on one background saver. Clicking through a setting writes the file once or twice instead of every
  click. Reading a file sees a save that is still waiting, which also fixes a rare loss of chunk ages when leaving a
  dimension and coming back within a moment (the older file on disk was read, then saved over the newer one).
  Everything still waiting is written when the game closes.

## 6.13.4
- Fix: oak and dark oak logs (mineshaft, woodland mansion markers) and plain terracotta (ruins) were structure markers
  since 6.13.0. Whole forests and badlands are made of them, so a structure could spread over the land around it and
  surface bases there were judged "inside a mineshaft"; every forest chunk also went through the slow marker check.
  They are removed, also from your saved marker lists.
- Fix: merging nearby areas could chain: each area joined any other within 40 blocks, so a long town or a row of
  bases became one huge area. Areas now join a group only when they are within the merge distance of its centre.
- Fix: the clean-up of remembered areas could delete a real base inside a structure while only part of it was
  loaded. It now only forgets an area when a natural area is seen right there at that moment, no player-made area is
  near, and the area was never saved as a base inside a structure (and was never starred or tagged).
- "Hidden as natural" is now "Natural areas now", since with Label they are shown greyed out, not hidden.

## 6.13.3
- Fix: a whole structure merged into one area could still pass as a base (a trial chamber showed 43%): 10% of a very
  large pile of chests, copper and redstone still reached the per-type caps. Inside a structure, everything the
  structure makes by itself now adds at most "Max per type" x "Natural signals kept" points in total (2.5 points, about
  4%, by default) and never counts towards the variety bonus. A base inside a structure is judged on what players make.
- Areas inside a structure are named after their strongest player-made signal ("Possible base (furnace) (inside a
  trial chamber)"), not the structure's own blocks.

## 6.13.2
- Fix: structures far away were scored before they were recognised. Structure markers (trial spawners, vaults, tuff
  bricks, copper bulbs...) were only collected by the slow deep scan, which reaches far chunks long after the quick
  scan, so a trial chamber's chests and waxed copper showed (and were remembered) as a 100% base. The quick scan now
  also collects markers in any chunk the deep scan has not reached yet.
- Areas already remembered by mistake are forgotten once their structure is recognised (unless starred or tagged).

## 6.13.1
- Ancient cities are recognised as a whole even when their centre (the reinforced deepslate portal) is not loaded:
  many more of their building blocks are markers (deepslate brick, tile and polished variants and walls, cobbled
  deepslate walls, polished basalt, gray and light blue wool and carpet, soul fire and soul sand, dark oak fences,
  packed and blue ice), skeleton skulls are good evidence (2 each), and wardens count as evidence.
- Inside an ancient city, its ice room no longer counts as a player's ice highway, and sculk redstone (comparators,
  repeaters, note blocks, pistons, observers, targets) and candles are turned down. Reach raised to 112 blocks.
- Structure zones now also link by height (32-block bands, one band up or down), so wool, ice or deepslate builds on the
  surface can no longer stretch an underground structure up to the surface, and a base above a city stays separate.
- Your ancient city marker list gets the new blocks automatically.

## 6.13.0
- Whole structures: marker blocks are now linked chunk by chunk (up to one empty chunk apart) into one zone per
  structure, and the zone is proven by all its evidence together. A mineshaft corridor far from any cobweb, or a
  trial chamber room away from its spawners, is now recognised as part of the structure.
- Stricter inside structures: only what players make and the structure does not (beds, furnaces, ender chests,
  shulkers, beacons, signs, portals, farms...) keeps its full value. Everything else, including redstone in trial
  chambers and chest minecarts in mineshafts, counts at "Natural signals kept".
- New structures: woodland mansions (evokers, vindicators), pillager outposts (pillagers), ruins (suspicious sand and
  gravel: trail ruins, ocean ruins, desert wells and pyramids). More markers for mineshafts (logs) and trial chambers
  (waxed copper, copper doors and trapdoors, crafters). Added to your marker lists automatically.
- One entry per structure: all areas inside one structure become one area. Areas outside structures whose centres
  are within 40 blocks are joined too (Detection > Merge nearby areas, Merge distance).
- Natural areas: "Label" (default) shows up to two of them greyed out at the end of the HUD list as
  "Chests (might be a mineshaft)"; "Hide" leaves them out. Either way they are never remembered, pinged, sent to
  JourneyMap or used as the arrow target. A real base inside a structure is shown as "... (inside a mineshaft)".
- Remembered areas inside a recognised structure, with no player-made area near them, are forgotten automatically,
  unless you starred or tagged them.
- Detection page shows how many structures were recognised.

## 6.12.0
- New look for All settings, in the style of modern config screens: a sidebar with a search box and the categories,
  and one long scrolling list of every setting with a centered title per category. Clicking a category jumps to it;
  the sidebar highlights the category on screen. Values sit on wide buttons (ON green, OFF red), number settings use
  < and > around the value, and a line above the bottom bar explains whatever you point at.
- Search filters every setting by name and description, across all categories.
- Bottom bar: Panic on the left, Done on the right, live status (detection, areas, tools, fps) in the middle.

## 6.11.3
- Fix: build error against real 26.3 (the chunk packet no longer has getX/getZ). The chunk hook now finds the
  packet's coordinates once by reflection (getX/x, or a ChunkPos), and stays quiet if none fit.
- Fix: fabric.mod.json in the source is valid JSON again (Loom warned "Failed to parse"); the JourneyMap entrypoint
  is added at build time only when the plugin is compiled in.

## 6.11.2
- Build: a missing JourneyMap API version no longer fails the build. Gradle tries the configured version, then its
  -SNAPSHOT, and if neither exists it builds without the JourneyMap plugin and prints a warning (chat locations still work).
- Build: JourneyMap's own maven (jm.gserv.me, releases and snapshots) is searched first.

## 6.11.1 (bug check and performance pass)

### Fixes
- Placements were never reported while you were alone without the block-update hook: the slowed watch (every 12 s)
  was longer than the 10 s "recent scan" window. The window now stretches with the watch interval.
- Changing "Obsidian from Y" did not rescan, so the old height stayed in effect until something else changed.
- Saving chunk ages after a long trip (several MB) froze the game for a moment every 5 minutes. Saves now run on a
  background thread, in order; quitting waits for a save in progress instead of cutting it off.
- A damaged or hand-edited file with a missing dimension (remembered areas, muted spots, quiet zones) could crash the
  area rebuild or the HUD every frame. Such entries are repaired when loaded.

### Performance
- Muted spots: each area rebuild only checks the mutes near the loaded area (300 mutes, 5000 signals: 2 ms -> 0.02 ms
  per rebuild).
- Chunk queue: sort keys are worked out once per chunk instead of on every comparison (radius 32: 8 ms -> 1.3 ms per
  refill, which happens on every chunk you cross).
- Deep scan: structure markers are counted in an array instead of a map keyed by new strings (a busy section:
  0.18 ms -> 0.01 ms), and runs of uninteresting blocks are skipped.
- Sign text (read by reflection) is read at most once per rescan interval, not on every quick watch rescan.
- New-chunk palette: only sections whose corner can decide are read.
- Block-update hook: updates are dropped straight away while detection is off, panic is on, or nothing uses them.
- Best-next ranking (HUD arrow, summary) is worked out at most once a second.

## 6.11.0
- Real JourneyMap plugin (API 2.0.0): waypoints are added directly to the map in a "Trace Scout" group, coloured by kind,
  one per chunk, automatic ones not saved. Chat locations remain as the fallback when the plugin is not running.
- "Remove Trace Scout waypoints" (Display page) and "Clear JM" (summary). Display page shows direct / chat-link mode.
- Build: optional compile-only JourneyMap API dependency (`journeymap_api_version`); empty builds without the plugin.

## 6.10.0
- Summary screen (Leads / Activity / Session) with Arrow, Copy and JourneyMap buttons per lead, "All leads to
  JourneyMap" and "Copy all leads". Opens from the quick menu, Menu > Overview, or a new key.
- JourneyMap link: locations in JourneyMap's chat format, written to your own chat window only. New strong areas and
  world events are posted automatically while JourneyMap is installed (tool `journeymap`).
- Quick menu: "Summary..." and a one-click "Best next area" arrow.

## 6.9.0

### New
- Chunk ages are saved per server and dimension (compact: 1 KB per 32x32 chunks) so trails build up across sessions.
- Scan ahead: when travelling fast, the chunks you are heading into are scanned first and deep scans behind you skipped.
- Real base / false alarm marks (keys, menu, `/tracescout mark real|false`) teach the points per signal type for that
  server (x0.3 to x2.0). `/tracescout learn list|reset`.
- Arrow mode "Best next area".
- Nether links: remembered areas in the other dimension point to spots here (x8 / /8); nearby areas score x1.2.
- "Possible stash" label for storage-only areas.
- Obsidian signal (above y 40 in the Overworld, any height in the Nether, never in the End) and a ruined portal
  structure filter.
- Chunk map HUD box (off by default).
- World events: wither spawns, End portals opening and dragon kills that the server announces to everyone, on the HUD,
  in remembered areas, the log, a ping, and the "Last world event" arrow mode. `/tracescout events`.
- New tools: `chunkmemory`, `scanahead`, `learning`, `netherlinks`, `stash`, `worldevents`, `chunkmap`.

### Fixes
- A chunk you generated yourself no longer turns "old" when it loads again, which could make your own path show up as
  an old-chunk trail. A chunk now keeps the verdict of its first arrival.

## 6.8.0
- **Palette method** for new-chunk detection (tool `newchunkpalette`, on by default): judges each chunk section by
  whether its block list starts with air (built in placing order: generated just now) or with the block in its corner
  (rebuilt in position order when saved: old). Gives answers for dry chunks without liquid. The liquid method always
  wins over it, and the palette switches itself off for the dimension if it keeps contradicting the liquid method
  (for example when a server's anti-xray rewrites chunk data). The list is read by reflection and the reader turns
  itself off with one log warning if this Minecraft version lays it out differently.
- Detection page: palette switch and a live agree/disagree count.

## 6.7.1
- `/tracescout players`: everyone loaded near you (coordinates, distance, direction, height, gear, friend/watch tags),
  nearest first, then up to 10 players seen earlier in this dimension with their last known position and time.

## 6.7.0

### New
- **Instant placements**: a packet hook sees each block change the server sends. Placements and removals are reported
  the moment they happen, and nearby chunks are no longer rescanned every few seconds once the hook is seen working.
  The hook fails soft (skips itself) if Minecraft renames the hooked methods; the old rescanning then takes over.
- **New-chunk detection** (liquid method): chunks are marked old (already had flowing liquid on arrival) or new (liquid
  started flowing right after arrival). Optional weaker guess from bursts of block updates.
- **Old-chunk trails**: a HUD line and a new arrow mode ("Old-chunk trail") for routes of old chunks through new land.
- Areas inside chunks generated just now keep only 25% of their score; areas in old chunks inside new land get x1.25.
- Notice when a world looks pre-generated (no new chunks at all).
- **Baritone** (optional, by reflection): follow an old-chunk trail and stop at the first strong area; walk to the arrow
  target (`/tracescout goto`); `/tracescout stop`. Following is never saved as on and stops on panic, disconnect,
  dimension change, detection off, or a lost trail.
- New tools: `instant`, `newchunks`, `newchunkguess`, `follow`, `followstop`. New keys (unbound): follow trail, walk to target.
- Menu: chunk tracing settings on the Detection page, Baritone buttons on the Overview page, hook status on the
  Performance page. New help page.

### Tests
- Tests for new/old chunk rules and the trail finder.

## 6.6.0

### New: switch every tool on or off
- New Tools page in the menu (and "Tools on/off..." in the quick menu) with a switch for every feature, grouped by kind.
  A tool that is off costs nothing to run.
- New switches for things that used to be always on: signal blocks, portals, ice highways, strip mines, dropped items
  and XP, custom mobs, copper age tags, join/leave tracking, watch-list alerts, quiet zones.
- Low-cost mode (one click) switches off the most expensive tools; turning it off puts them back.
- `/tracescout tool <name> [on|off]`, `/tracescout tool list`, `/tracescout tool all on|off`, `/tracescout tool lowcost`,
  `/tracescout tool defaults`, with tab completion.

### Fixes
- Natural structures only count in their own dimension, and common building blocks (sea lanterns, purpur, end rods,
  nether bricks, nether wart, dirt paths, hay bales, mossy cobblestone) are weak evidence only. Before, a few sea lanterns
  or a wart farm could mark a real base as a structure and cut most of its points to 10%. Plain blackstone is no longer a
  bastion marker (whole basalt delta biomes are made of it); it is removed from existing configs automatically.
- Structure-only mobs (shulkers, guardians, blazes, wither skeletons, piglin brutes) now count as structure evidence,
  and spawners count for fortresses and bastions.
- Auto-mute needs one continuous stay; time no longer adds up across separate visits.
- Double chests and beds count once instead of twice. With double chests set to 0 points, a double chest now counts
  as ordinary chests instead of not at all.
- Dropped items and XP stop counting after the signal time limit even if they are still lying there (before, they were
  dropped and re-added with a fresh time).
- Walkable (3-high) staircases are detected.
- Strip mines, staircases, wide tunnels and 2x2 shafts that cross a chunk border are found (once). Before, a tunnel
  needed 12 blocks inside a single chunk.
- Placement tracking notices a block replaced by a different signal block at the same spot (a chest swapped for a
  shulker box), without false reports when a chest becomes part of a double chest.
- Settings, remembered areas and muted spots are saved crash-safe (temporary file, then a single move). A file that
  cannot be read is kept as `.broken-<time>` instead of being overwritten by the next save.
- Friend and watch-list names in the config file are matched regardless of capitals.
- Server profiles share one friends list and watch list with the main settings.
- Investigation mode stays locked where it was set instead of drifting to neighbouring areas.
- "Mute what I'm looking at" no longer mutes an area behind you when nothing is in view.
- New-area pings and visited portals are reset when you join another server.
- `/tracescout weight` accepts quoted namespaced ids. The rescan and budget command ranges match the menu's limits.
- Values that were never range-checked (time limits, trail settings, radii, multipliers) are now kept in sane ranges.
- Remembered areas merge into the nearest saved area, not the first one in range.
- Menu: fixed descriptions that did not match what the setting does (portal line, trail, live activity, investigation),
  moved "Report radius" to the placements section, the tunnel length choices stop at 16 (the most the finder supports),
  and the sidebar fits on short screens.

### Performance
See "Performance (v6.6)" in the README.

### Tests
- JUnit tests for the shape finder, grouping, sign matching, structure rules and safe saving (`./gradlew test`).
