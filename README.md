# Trace Scout 7.0.0 (Fabric, Minecraft 26.2 & 26.3, client-side)

Original client-side implementation of a player-activity finder mod for Minecraft. Passive only: it never sends packets to the server and only inspects data the server already sends to a normal vanilla client.

See [GUIDE.md](GUIDE.md) for the full player and technical guide, and [CHANGELOG.md](CHANGELOG.md) for version history.

## License & Forks
Released under the **GNU General Public License v3.0 (GPL-3.0-only)** (see [LICENSE](LICENSE)).
Feel free to read the code or fork this repository to build your own mod (as long as distributed forks also stay under GPL-3.0). Source is hosted here for transparency and forks; I do not actively manage issues or pull requests here. Releases are posted on CurseForge.

## Build
Requires JDK 25, Fabric Loader 0.19.5+, and Fabric API 0.160.0+. One branch builds both Minecraft 26.2 and 26.3:

    ./gradlew -Pmc=26.2 test build   # builds dist/tracescout-7.0.0+26.2.jar
    ./gradlew -Pmc=26.3 test build   # builds dist/tracescout-7.0.0+26.3.jar
    ./build-all.sh                   # builds both targets
    ./gradlew test                   # runs the JUnit test suite (300+ tests)

## Minecraft 26.3
26.3 replaced GLFW with SDL for input, so the key bindings use `InputConstants.Type.KEYBOARD` and `InputConstants.KEY_*`
instead of GLFW constants (the default key is still X). Settings and saved data carry over unchanged.

## What it does
- Scans loaded chunks for player-made signals (point values are editable) and groups them into scored areas.
- Confidence = points / "100% at" setting (default 60 points). Each signal type can add at most "Max per type" points to one area.
- Natural structures (trial chambers, ancient cities, mineshafts, villages, strongholds, nether fortresses, bastions,
  end cities, ocean monuments, jungle temples, dungeons) are recognised from telltale blocks. Evidence comes in three
  strengths: blocks you cannot get in survival (trial spawner, vault, spawner, reinforced deepslate) are enough on their
  own, signature blocks (sculk, copper bulbs, cobwebs) add 1 each, and everyday building blocks (planks, fences, tuff
  bricks, rails) add only a little and can never prove a structure alone. Chest minecarts count as mineshaft evidence.
  Inside a recognised structure, the signals it creates by itself (its chests, rails, torches, lit areas, corridors and
  other dug shapes) are scaled down to "Natural signals kept" (10% by default). Things players add, like furnaces, beds,
  ender chests and beacons, keep full value, so a real base built inside one still shows up. The Performance page and
  Detection page show how many areas were hidden this way. Marker lists live in `config/tracescout.json` under `structureMarkers`.
  Each structure only counts in its own dimension (a nether wart farm in the Overworld is not a fortress). Building blocks
  players use a lot (sea lanterns, purpur, end rods, nether bricks, dirt paths, hay bales, mossy cobblestone) are weak
  evidence only. Village bells, gilded blackstone and spawners are strong evidence, and so are mobs that only spawn in a
  structure: shulkers (end city), guardians (ocean monument), blazes and wither skeletons (fortress), piglin brutes
  (bastion) and loot minecarts (mineshaft). End cities, fortresses and bastions can also be recognised from a large
  amount of their building blocks alone.
- Dimension scoring: Nether x1.25, outer End islands x1.75 (more than 1000 blocks from 0,0), End main island x0.6.
- Block signals: chests (single/double), ender chests, shulkers, beacons, conduits, lodestones, enchanting tables, crafting and
  workstations, redstone parts, TNT, item frames, armor stands, beds, rails, farmland, torches/lanterns/lamps/campfires,
  signs, banners, player heads, lit nether portals, dropped items and XP orbs.
- Dug shapes with per-dimension height ranges: Overworld (diamond band bonus), Nether (ancient debris band bonus), End.
  1x2 strip mines, diagonal staircase mines (2 or 3 blocks tall), vertical 1x1 / 2x2 shafts, 3x3 tunnels. Shapes that
  cross a chunk border are found once, by the chunk that holds their middle. Blue/packed ice highways.
- Sign text: keywords (base, farm, ...) and the names of players on the server (tab list plus nearby players).
- Mob signals: villager halls, iron golems, livestock pens, tamed pets parked away from players, leashed mobs,
  name-tagged mobs and named armor stands, parked boats and minecarts, maps in item frames.
- Lit areas: bright cave/nether air with no natural light source nearby (lava, fire, glowstone, ... are excluded).
- Built-block clusters: dense planks, cobblestone, concrete, glass, quartz and similar. Capped low, so they only support other evidence.
- Nether roof: any block above the bedrock roof (y 128+) is player-placed.
- Recent placements and removals: signal blocks that appear or disappear in chunks being watched, credited to the nearest
  other player (a guess, not proof). Reloaded chunks are ignored, and only events within the report radius are shown.
- Trail: only shown for several well-spaced, roughly straight, recent drop/XP points. Farms and fights do not qualify.
- Remembered areas: strong areas are saved per server (`config/tracescout/areas-<server>.json`) and marked visited when you
  walk up to them. Browse them in the menu, copy coordinates, or export them to `config/tracescout/exports/` (.csv and .txt).
  "Remembered" is also an arrow mode.
- Player sightings: other players seen on your client, with last-seen position. `/tracescout players` lists everyone
  loaded near you right now (coordinates, distance, direction, height, gear; friends and watched players tagged),
  nearest first, then up to 10 players seen earlier in this dimension with their last known position and how long ago.
  It only knows about players the server has sent to your client.
- Copper age tag on areas: [old] or [new] from the oxidation stage of nearby unwaxed copper.
- Live activity: fishing bobbers, ender pearls, fireworks, primed TNT, arrows and tridents that belong to another player.
- More block signals: paintings, waxed copper, lecterns, jukeboxes, note blocks, cauldrons, composters, grindstones,
  stonecutters, looms, cartography/fletching tables, honey/slime blocks, lightning rods, decorated pots, chiseled
  bookshelves, daylight detectors, target blocks, scaffolding, cakes, candles. You can also give points to any mob
  (for example `warden`) through `/tracescout weight warden 3` or the config file.
- New-area ping (action-bar message and a sound) for strong areas.
- On-screen marker where the arrow target is (or an edge arrow when it is off screen). Toggle in the menu.
- HUD, investigation mode, quiet zones, Xaero's Minimap waypoints (optional, reflection-based, untested).

## Filtering and stealth (v6)
- Friends: ignored for sightings, placement credit, live activity and sign names. Watch list: a notice when they join or appear.
- Muted spots: areas inside are hidden. A spot you stay next to for a few minutes without leaving is muted automatically
  (stepping away for more than 15 seconds starts the timer over, so visiting someone else's base never adds up to a mute).
  Spawn filter: signs, banners, frames, named mobs and similar near the world spawn are ignored.
- Presets (Quiet, Balanced, SMP, Anarchy) and optional per-server settings (`config/tracescout/profile-<server>.json`).
- Panic key: hides the HUD, stops scanning, sounds and messages until pressed again. Quiet messages mode removes action-bar text.
- Player log (joins and leaves, from the tab list) and a placement log in `config/tracescout/logs/`.

## Performance (v6)
- Two scan passes: a fast one for blocks that have points (every 30 s, every few seconds near you when placement tracking
  is on) and a deep one for shapes, lit areas, built blocks and structure markers (every 240 s, every 60 s within 2 chunks).
- Areas are only recomputed when something changed. The HUD text is rebuilt 10 times a second instead of every frame.
- The scan budget shrinks automatically when the frame rate drops below a floor, and scanning pauses with the game.
- Menu > Tools > Performance shows live numbers (scan time, chunks per second, errors).
- A problem in one feature is caught and logged; it does not crash the game or stop the other features.

## Performance (v6.6)
- No more stutters from scanning: a chunk scan is only started when it fits in what is left of the tick's budget.
  Deep scans that take longer than a whole tick's budget are spread out (one every few ticks) instead of running every tick.
- Placement watching (rescanning nearby chunks every few seconds) runs at a quarter of the rate when no other player is
  around, since placements are credited to other players. Toggle: Performance > "Slower watch when alone".
- The quick scan skips the lookup for runs of the same block (stone, deepslate, air), about 2.5x less lookup work.
- The tunnel finder only copies the heights where the chunk has air, and classifies each run of blocks once.
- Mobs moving a few blocks no longer force the areas to be recomputed every second.
- Lead checks (which use reflection) only run on mobs that can wear a lead.
- Structure markers for other dimensions, and for a filter that is switched off, are not collected at all.
- The HUD no longer builds the dimension name or reads the field of view by reflection on every frame.
- The Performance page shows the average time of one quick and one deep chunk scan.

## Summary screen and JourneyMap (v6.10)
- **Summary** (quick menu "Summary...", Menu > Overview, or its own key): one page with three tabs.
  *Leads*: the best places to visit now, live and remembered, ranked like the "Best next area" arrow.
  *Activity*: the old-chunk trail, recent world events, placements and players seen.
  *Session*: time played, areas, placements and players this session, chunk ages, learned marks, hook and palette
  status, scan cost and errors. Every lead or event row has **Arrow** (lock the arrow on it), **Copy** (coordinates)
  and **JM** (JourneyMap) buttons; the footer sends all leads to JourneyMap or copies them all.
- **JourneyMap** (v6.11): a JourneyMap plugin (API 2.0.0, which JourneyMap 26.3 implements) adds waypoints straight onto
  the map, in a "Trace Scout" group: new strong areas yellow, stashes orange, world events red, leads you send from the
  summary cyan. Automatic ones are not saved by JourneyMap (they go when you leave the dimension or the game); ones you
  send yourself are. One waypoint per chunk: a newer one for the same spot replaces the old. "Remove Trace Scout
  waypoints" (Display page, or "Clear JM" in the summary) deletes them all. Tool `journeymap`.
  - The plugin lives in `src/journeymap` and is the only code that touches JourneyMap's classes; JourneyMap starts it
    through the `journeymap` entrypoint. Without JourneyMap the rest of the mod is unaffected.
  - Building: the API is a compile-only dependency from JourneyMap's maven (`journeymap_api_version` in
    gradle.properties, default `2.0.0-26.3`); it is never bundled, as its license requires. If Gradle cannot find that
    version, look up the exact one at https://maven.blamejared.com/info/journeymap/journeymap-api-fabric/ , or set the
    property empty to build without the plugin.
  - Fallback: if the plugin did not start, spots are written into your own chat window as JourneyMap locations
    (`[x:#, y:#, z:#, dim:#, name:text]`), which JourneyMap makes clickable. Never sent to the server. The Display page
    shows which mode is active.
  - Xaero's Minimap support is still there, off by default.

## Smarter hunting (v6.9)
- **Chunk ages are remembered** per server and dimension (`config/tracescout/chunkages-<server>-<dimension>.json`,
  1 KB per 32x32 chunks), so old-chunk trails build up across sessions. A chunk keeps the verdict it got when it was
  first seen: a chunk you generated yourself stays "new" when it loads again, so your own path never turns into an
  old-chunk trail. Detection > "Forget saved chunk ages" or `/tracescout chunks forget` starts over. Tool `chunkmemory`.
- **Scan ahead when fast**: above about 12 blocks a second (elytra, horses, boats on ice), chunks are scanned in
  order of how close they are to where you will be in 3 seconds, and deep scans of chunks behind you are skipped.
  Performance page shows your speed. Tool `scanahead`.
- **Learn from your marks**: after visiting an area, mark it a real base or a false alarm (keys, Overview page, or
  `/tracescout mark real|false`). Every kind of signal in it is nudged up (real) or down (false) by its share of the
  area's points, between x0.3 and x2.0, saved per server (`learn-<server>.json`). A real base is also starred and
  tagged Base in your remembered areas; a false alarm is muted. `/tracescout learn list|reset`. Tool `learning`.
- **Best next area** (arrow mode): ranks live and remembered areas by confidence, lowered if visited, raised near
  Nether links, divided by distance (300 blocks halves it).
- **Nether links**: remembered areas in the Nether point to Overworld spots (x8) and back (/8). The HUD shows the nearest
  link and areas near one score x1.2 and are labelled "[nether link]". Tool `netherlinks`.
- **Stash label**: areas that are at least 70% storage (shulkers, ender chests, chests, barrels; 10+ points) with
  hardly any beds, furnaces, farms or workstations are labelled "Possible stash". Tool `stash`.
- **Obsidian** counts as a signal (0.5 points) above y 40 in the Overworld and anywhere in the Nether, never in the
  End. Ruined portals (crying obsidian, netherrack, magma, gold blocks) are now a natural structure, so they do not
  count as bases.
- **Chunk map** (HUD box, off by default): new chunks blue, old orange, areas yellow, the arrow target cyan, you in the
  middle. Size and cell size on the Display page; move it in the HUD editor. Drawn from a cache rebuilt ten times a
  second, with neighbouring chunks merged into one rectangle. Tool `chunkmap`.
- **World events**: vanilla tells every player when a wither spawns, an End portal opens or the dragon dies, with the
  spot it happened. These show on the HUD, go into your remembered areas and the log, ping, and can be the arrow
  target ("Last world event"). A wither's dimension cannot be known (it is sent to everyone). When the position given
  is right next to you, the server has probably hidden it, and it is shown as such. `/tracescout events`. Tool `worldevents`.

## Instant placements, chunk tracing and Baritone (v6.7)

**Instant placements.** A small hook (a mixin on `ClientPacketListener`) sees each block change the server sends, the
moment it is applied. Placements and removals are reported straight away and exactly, and the nearby chunks no longer
need rescanning every few seconds, which saves work. The hook only reads what the packets already put into your world.
If Minecraft renames the hooked methods in an update, the hook skips itself (it never crashes the game) and the mod
falls back to rescanning. Menu > Performance shows whether it works ("Block-update hook: working").
Tool: `instant`.

**New-chunk detection.** World generation only places still liquid; water and lava start flowing the first time a
chunk is ticked. So:
- a chunk that already contains flowing liquid when it arrives was loaded by someone before: **old**;
- a chunk where liquid starts flowing within 30 seconds of arriving was generated just now: **new**;
- **palette method** (tool `newchunkpalette`, on): each chunk section arrives with its list of block kinds. A section
  generated just now lists blocks in the order they were first placed, starting with air (generation starts from an
  all-air section). A section loaded from disk had its list rebuilt in position order when it was saved, so it starts
  with the block in the section's corner. Each section whose corner is solid and whose list holds 2 to 16 kinds votes;
  a chunk needs at least 2 votes and a 4 to 1 majority. This answers dry chunks the liquid method cannot. Liquid
  evidence always wins over it. A world generated recently and not saved yet looks new until the server unloads it.
  If the palette keeps disagreeing with the liquid method (8+ disagreements, 3x more than agreements), it switches
  itself off for the dimension and forgets what it decided alone; Paper's anti-xray (off by default) rewrites chunk
  data in a way that would cause this. Detection > "Palette check" shows how often it agreed;
- chunks with neither stay unknown. Optionally (tool `newchunkguess`, off by default) a burst of other block updates
  right after arrival marks a chunk as probably new. Liquid poured or blocks changed within 16 blocks of a player are
  ignored.

What it is used for:
- **Old-chunk trails**: old chunks running through otherwise new land usually mark a route someone travelled. The HUD
  shows "Old-chunk trail: N chunks, end 340m NE", and the arrow mode "Old-chunk trail" points at the far end.
  A blob instead of a line shows as "Old patch".
- **Scoring**: nothing player-made can be in a chunk generated just now, so areas there keep only 25% of their score
  (Detection > "Areas in new chunks"). An area in an old chunk inside new land gets x1.25.
- **Pre-generated worlds** (made with a tool like Chunky) look old everywhere; the HUD says so instead of guessing.
  On Paper, this is the only server-side counter, and Paper's maintainers declined to block the technique itself.

Tool: `newchunks`. Chunk ages are kept for 128 chunks around you and forgotten on a dimension change.

**Baritone (optional).** Needs Baritone installed (there is no 26.3 build of Baritone yet; the link uses Baritone's
public API by reflection, so it starts working once one exists). Goals are given to Baritone directly; nothing is ever
typed into chat.
- **Follow trails** (tool `follow`, key "Follow old-chunk trail", or the Overview page): walks along the old-chunk trail,
  aiming a few chunks past its far end so it keeps going as land loads. It stops by itself when a strong area shows up
  (tool `followstop`), the trail is lost for 30 seconds, you change dimension, disconnect, press panic, or switch
  detection off. It is never saved as on: it must be switched on again every session.
- **Walk to the target**: `/tracescout goto` (or the key) sends Baritone to whatever the arrow points at.
  `/tracescout stop` stops both.
- Automatic movement is botting: fine on anarchy servers, bannable on most others, and anticheat plugins look for it.

## Tools: switch every feature on or off (v6.6)
Every feature is a tool with its own switch: Menu > Tools (or X > "Tools on/off..."), or the command
`/tracescout tool <name> [on|off]` (without on/off it flips; `/tracescout tool list` shows them all with their state).
A tool that is off costs nothing: the scans skip the blocks, mobs and shapes it would look for.

| Group | Tools |
|---|---|
| Scanning | `blocks` (signal blocks, frames, stands), `signs`, `portals`, `netherroof`, `lit`, `built`, `ice`, `drops`, `copperage`, `scanahead` |
| Mining shapes | `strips`, `stairs`, `shafts`, `wide` |
| Chunk tracing | `newchunks`, `newchunkpalette`, `chunkmemory`, `newchunkguess` |
| Mobs and objects | `decor`, `villagers`, `pens`, `pets`, `named`, `vehicles`, `live`, `custommobs` |
| Players | `instant`, `placements`, `removals`, `sightings`, `joinleave`, `watch`, `trail` |
| Areas and alerts | `journeymap`, `learning`, `netherlinks`, `stash`, `worldevents`, `structures`, `dimscore`, `memory`, `automute`, `spawnfilter`, `quietzones`, `ping`, `pingsound`, `xaero` |
| Automation | `follow`, `followstop` |
| Display | `hud`, `infobox`, `compass`, `chunkmap`, `perfbox`, `marker`, `portalline`, `memoryline`, `crossdim`, `gear`, `joinlines` |
| Logging | `logplacements`, `logplayers` |

Shortcuts: `/tracescout tool all on|off` (every scanning, mining, chunk tracing, mob and player tool; not Baritone), `/tracescout tool lowcost`
(switches off the expensive ones: lit areas, built blocks, ice, copper age, stairs, shafts, wide tunnels, villagers,
pens, pets, vehicles, trail) and `/tracescout tool defaults`. The same buttons are at the top of the Tools page, and
low-cost mode is also a button in the quick menu.

## Natural structure filter (v6.13)

Structures are found whole: every chunk holding marker blocks of one structure is linked to the others within two
chunks, so a mineshaft's whole network (planks, fences and rails, with cobwebs and a spawner somewhere) becomes one zone,
proven by all of its evidence together. Areas inside a zone (its chunks, one chunk around, and the height range of its
markers) belong to it; areas close together in it are merged into one entry (by distance since 6.16.1). Inside a structure, only what players make and the structure does
not keeps full value. Natural areas are labelled "(might be a mineshaft)" on the HUD or hidden (Detection > Natural
areas), and are never remembered or pointed at. See also "Natural structures" above. Settings: Detection > Natural structures (filter on/off, natural signals kept, evidence
needed, and a live count of areas hidden). Old saved values are moved over automatically and the new markers are added to
your marker lists.

Since 6.13.5 a structure only claims what is near its own markers, at their height, in the chunk an area is in (a
mineshaft deep below no longer claims the base above it). Chains of everyday blocks (planks, fences, rails) also stop
at chunks where players have built, so a plank town next to a mineshaft stays a town (Detection > "Kept out of
structures"); a corridor with a furnace left in it still links through.

## Structure shapes (v6.19)
Trace Scout knows the exact shape of Minecraft 26.3's structure pieces: village houses of every biome, abandoned camp
tents, trial chamber rooms, ancient city buildings, bastion units, outposts, trail and ocean ruins, shipwrecks, ruined
portals, end cities and woodland mansion rooms (645 pieces, made from the game's own templates). When the scan sees a
telltale block of a piece (a straw bed, a bell, a copper bulb...), the piece is tried in all its turns, block by block,
within a small time budget. A piece matches only when its blocks are where they should be and its rooms are open,
so a player's build of the same blocks never does.

Inside a recognised piece:
- its own beds, chests, furnaces and lights are dropped (they are the structure's, not just counted less);
- a bed, furnace or chest that is not in the template was added by someone and counts in full;
- template beds, chests or workstations that are gone count as a visit ("structure changed", 0.6 points). Mobs only
  spawn near players, so even a creeper hole means someone was close. Torches and farmland are not checked.

Order of use: with a seed, structures are placed from it; pieces recognised by shape count whether or not there is a
seed (and a seed cannot overrule them); everything neither covers (strongholds, dungeons, mineshafts, pieces made only
of everyday blocks) is judged by its blocks as before. Setting: "Structure shapes" (on by default).

## Seed mode (v6.18)
If you already know the world seed (it is your own single-player world, or the server publishes it), Trace Scout can
place natural structures exactly instead of guessing them from their blocks. Enter it in All settings > World seed
(type it, or paste it), or type `/tracescout seed <seed>`, once per
server (as `/seed` shows it; text seeds work too), `/tracescout seed` to see how it is doing, `/tracescout seed clear`
to forget it. In your own single-player world the seed is used automatically (setting "Seed from single player").

- The mod never works out, cracks or guesses a seed. It only uses one you give it.
- Structure starts are worked out only around chunks you have loaded, to judge those chunks. It is not a structure
  finder, and nothing is shown for land you have not loaded.
- A start in a loaded chunk is checked against the biome your game received, as Minecraft does; structures the
  biome does not allow are not there. Starts outside loaded chunks cannot be checked and only keep a structure possible.
- With a seed: a desert village is a village even far from its bell, cut sandstone in it is not "ruins", cobwebs in
  a woodland mansion or an abandoned camp are not a mineshaft, and igloos, witch huts and shipwrecks are known (they
  have no telltale blocks).
- Self-check: blocks only one structure has (trial spawners, reinforced deepslate, bells) are compared with the seed.
  If three or more have no matching start, the seed is wrong for this world (or the server uses a separate
  structure seed, as Paper can) and seed mode switches itself off with a message.
- The rules (structure spacing, salts, biome lists) are read from your game's files, with Minecraft 26.3's bundled as
  a fallback. Strongholds (placed in rings by biome) and dungeons are still found by their blocks. Without a seed
  everything works as before.

## Big views and saving (v6.13.5)
- Above 6000 signals, signals of one kind in one small cube are combined before grouping, keeping every area's full
  points (it used to drop the weakest signals). Performance > "Grouped as" shows when this happens.
- Every file is written by one background saver, never on the game thread. Pending saves are written when the game
  closes, and reading a file always sees the newest save.

## Activity from packets (v6.14)
Besides scanning, Trace Scout reads a few packets the server sends to every player near a spot, so their game can show
what happens there. The line it keeps to:
- **Only what vanilla already shows you.** A chest lid opening, the crack on a block being mined, an anvil's sound:
  things your game draws or plays anyway, from packets every nearby player receives.
- **Nothing is sent.** No packet is ever sent to the server, so the server cannot see these hooks at all (it can still
  see the mod list).
- **Nothing hidden is recovered.** A player your game does not show (out of sight, or hidden by a vanish plugin) is
  never named or guessed; anti-xray, entity hiding and similar server choices are left alone; no packet is used beyond
  the range and purpose vanilla gives it, and no server bug is used.

What it adds: **Storage and workstations in use** (tool `inuse`: chests, barrels, ender chests and shulker boxes being
opened, anvils, grindstones, smithing tables, lecterns and jukeboxes being used), **Who is mining** (tool `breaking`:
removals credited exactly to the player cracking the block, and active mining as live activity) and **stronghold
portals** being filled with eyes (part of World events). Your own actions and your friends' are ignored.

**Map banners** (tool `mapbanners`, v6.15): banners players marked on maps in item frames near you, or on a map in your
hand, become remembered areas. Your game is never told where a map is, so the position is worked out from a marker it
does know exactly (the map's own frame, or you holding it) and the fixed grid all vanilla maps sit on: exact for the
map, within about a block (1:1) to 4 blocks (most zoomed out) for each banner, X and Z only. Maps that cannot be
anchored that way are skipped, not guessed. This reads only what your game is already drawing on the map.

## The menu (v6.12)

Open it from the quick menu (X > All settings) or with its own key. A sidebar on the left holds a search box and the
categories (Overview, Tools, Detection, Mining, Scoring, Display, Library, Performance, System). Every setting is in one
long list on the right, each category opened by a centered title: click a category to jump to it, and the sidebar
highlights the one on screen. Type in the search box to show only the settings whose name or description matches.
Point at a setting to see what it does on the line above the bottom bar. Every change saves immediately; Done closes
the menu and Panic hides everything. The list-style editors (points, remembered areas, friends, muted spots, quiet
zones, keywords, profiles, logs, help) open from "Open >" buttons and return to the menu with Back.

## Chunk map (v6.16)
Press **M** (or Quick menu > Chunk map, or `/tracescout map`) for a full-screen map of every chunk Trace Scout has
judged in this world: old chunks orange, new blue, unknown dark. Drag (or the arrow buttons) to move, scroll (wheel or two-finger trackpad swipe) to zoom,
hover for details,
click a marker or a chunk to point the arrow at it, copy it, or send it to JourneyMap. Layers on the left show areas
(yellow weak to red sure), remembered areas, map banners, world events, players seen, Nether links, the old-chunk
trail, and the natural structures the mod recognises around you (outlined in their colour; faint where blocks proved
nothing; a red X where players' builds stopped a structure's chain). Hover a chunk to see why. The HUD chunk map can show gaps between chunks, be round, mark unknown chunks with a faint checker and draw the
trail as a magenta line (Display page). On a multiplayer server, a line of orange through blue is someone's route; in
single player the map mostly shows where you have been before.

## HUD editor (v6.2)

Menu > Display > "Move and resize the HUD". The HUD is three boxes: Info (the main text), Compass and Performance
(FPS, scan time, chunks per second; off by default). Hold the left mouse button on a box to drag it, scroll the wheel
over it to resize it, and use the buttons at the bottom to show/hide it, change its background and opacity, nudge it,
or reset it. Boxes snap to the screen edges and center. Positions are stored as a fraction of the screen, so they stay
put if you change window size or GUI scale. If this Minecraft version does not allow scaling or mouse polling, the
editor says so and the buttons still work.

## Controls
- `X` opens the **quick menu**: a small window with the settings you change most (detection, HUD, compass bar, arrow target,
  investigation, radius, confidence, rescan, scan budget, placements, Xaero), plus buttons to the points editor, remembered
  areas, the HUD editor, and **All settings**.
- **All settings** opens the full sidebar menu (Overview, Detection, Mining, Scoring, Display, Library, Performance, System)
  for in-depth configuration. You can also bind "Open full settings" under Controls > Trace Scout to open it directly.
- Unbound by default (set under Controls > Trace Scout): open full settings, toggle detection, toggle HUD, cycle arrow mode,
  toggle investigation, copy target coordinates, panic, mute the area you are looking at, follow old-chunk trail (Baritone),
  walk to the arrow target (Baritone), mark area as real base, mark area as false alarm, open the summary.
- `/tracescout why` explains how the area you are looking at was scored and which structures were considered.
- Commands still exist (`/tracescout status|players|mark|learn|events|chunks|radius|threshold|rescan|budget|weight|quiet|portal|tool|goto|stop`) but are optional.
  Ids from other mods can be given points with quotes: `/tracescout weight "somemod:thing" 3`.

## Notes
- Server staff can see the mod list your client reports. Check your server's rules about tracking tools.
- The client cannot know who placed a block or how long a chunk has been inhabited.
- Plain huts with no signal blocks are only found indirectly (built blocks, lit areas, mobs, signs).
- Anything the server hides from your client (anti-xray, chunks beyond view distance) cannot be detected.
- If a build fails after a Minecraft update, the likely spots are `Hud.java` (drawing; also the compass bar), `Commands.java`,
  `TraceScoutClient.java` (keys), `Ping.java` (sound), `AreaMemory.java`/`Util.java`/`Labels.java` (reflection helpers)
  and `Tracker.java` (`LightLayer`, `SignBlockEntity`, entity helpers).
