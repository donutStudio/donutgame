# Zombie Survival

Solo/cooperative, endless Minecraft survival. Everyone joins one unnamed `GameTeam` through `newTeam()`. Inventories start empty; farming, crafting, hunger, enchanting, animal breeding and combat use Minecraft mechanics.

## Running

Build with JDK 25:

```powershell
.\gradlew.bat build
```

Install the rebuilt framework `build/libs/donutgame-1.0.0.jar`, the game jar `modules/zombie_survival/build/libs/zombie_survival.jar` in Donutgame's modules directory, and `maps/iv.dmap` in its maps directory. The framework jar is required because the module uses the new scoped navigation, block, environmental-event and asynchronous preparation APIs. Load with `/minigame load zombie_survival` (or specify the participating players).

The module's editable `config.yml` contains a single top-level `difficulty` from 0 to 1, default 0.5. This controls spawn pressure, progression speed, health/equipment progression, digging and phantom exposure. `max_days: 0` means endless. `friendly_fire: false` and `team_glow: true` configure the shared team. Time settings explicitly identify ticks or seconds.

## Lifecycle and performance

`beforeLoad()` registers an asynchronous preparation job with `prepareBeforeLoad(...)`. The framework waits for the world and completes preparation before teleporting/registering initial players. It waits for all initial joins before calling `onLoad()` or entering the countdown. The selected initial player count is available during preparation for resource scaling. Generation uses a bounded queue, at most eight jobs and approximately 2 ms per tick by default; an individual native tree operation is indivisible and can exceed that soft time budget. Preparation uses its own temporary worker, which stops when complete. Generation failures abort the load.

`onLoad()` assigns the team, clears inventories, sets spawnpoints and teleports players, cycling through map spawn points. During preparation/countdown, movement remains available while block changes, containers/inventories, interactions, food changes, damage, item use, pickup and dropping are blocked. `onStart()` enables survival interactions and starts gameplay and sidebar timers without teleporting players.

The game has one shared five-tick gameplay dispatcher. Native Minecraft AI continues ordinary navigation and combat; a rotating budget of four mobs per batch handles target retention and exceptional obstruction behavior. Block mining runs only over active damaged blocks, and revival runs only over event-created recovery attempts. Spawn searches, per-interval spawns, active damaged blocks, resource jobs and total tracked hostiles are all bounded. There are no per-mob timers and no recurring whole-world block/entity scans. A one-time entity inventory at start accounts for pre-existing supported hostiles.

The default hostile ceiling is 80, including phantoms; configurable up to a defensive upper bound of 256. Population pressure grows linearly rather than exponentially, and saved spawn budget is capped to avoid catch-up bursts. Distant controlled enemies are removed. Native natural spawning, reinforcements, patrols and spawners are disabled; breeding and custom spawns remain possible. This ceiling bounds game-managed enemies, not entities deliberately created by players or other plugins.

## Survival behavior

Nights introduce zombies, skeletons and spiders first, followed by variants, rare creepers and witches. Wither skeletons, bogged, rare vexes and zoglins enter much later. Armor progresses from leather through chainmail and iron to occasional late diamond pieces. Zombies may carry swords, axes, pickaxes or recognizable supplies. Equipment drops are uncommon and damaged, and extra iron requires native player kill attribution. Vanilla ordinary drops remain available.

Blocked zombies and related humanoids mine nearby relevant obstructions using vanilla block hardness, configurable blacklist/overrides, appropriate tool speed and diminishing group contributions. Damage belongs to the block, with vanilla cracks, swings, particles and hit/break sounds. Mining produces no items. Existing reachable paths take precedence over mining. Both a timeout and native path checks gate intervention; digging below a mob is limited to nearby underground targets.

Creepers have a small default spawn weight and first appear around day 6 at standard difficulty. After a sustained blocked approach within ten blocks of a target, they ignite their ordinary fuse. Players can fight, lure or retreat from them. Protected blocks are filtered from explosions.

IV's phantom height is **Y=4**, with six seconds of continuous exposed nighttime presence at standard difficulty and a per-player cap of two. Going below the threshold or under a roof resets exposure. Briefly crossing the threshold does not trigger spawning. Skeleton fire, climbing spiders and mining pressure remain relevant below it. Late fantasy enemies add further pressure.

Adaptive nighttime visibility uses artificial block light and hysteresis. Lighting shelters and paths reduces the effect. Weather rolls occur at dawn and can be adjusted with map metadata `weather.rain_chance` and `weather.thunder_chance`.

Deaths retain vanilla drops/messages and enter the framework's spectator state. A small, skinned head display and an interaction hitbox mark the fallen player. Right-click with food to reserve its **hunger points**, combining foods through repeated interactions, then hold sneak nearby for five seconds. Reservations are returned, or dropped if necessary, on interruption. Damage, moving away, death, stopping sneak and disconnection cancel an attempt. Successful revival consumes the reserved food, increments the shared cost, clears the marker and restores low health/hunger with short protection. Cost changes are rechecked before commitment. No equipment is restored.

New arrivals spectate; initial participants can reconnect within the configured grace period at their saved location using framework-maintained playing state. Explicitly leaving forfeits participation. Offline living players expire after the grace period. Solo death ends the game; completed nights alone count toward survival/victory. End handling is idempotent, stops gameplay systems and records the latest game's duration, nights, map, seed, initial player count, kills, deaths and revives in module storage.

## Map contract

World-backed maps require a list of `spawn` points and at least one `playable` region. Optional regions are `protected`, `mining`, `vegetation`, `no_generation` and `no_mob_spawn`. Optional points include `tree`, `water`, `animal_spawn`, `loot` and `mob_spawn`. Regions may be disjoint and uneven; physical immutable world boundaries handle irregular geometry. One shared protection policy serves enemy mining, generation, player changes, explosions, pistons, liquids, fire, growth and falling-block changes.

Custom metadata lives under `zombie_survival` in `map.yml`. It supports absolute `phantom_height`, `enemies.difficulty_multiplier`, and an optional complete `enemies.mobs` list of `type`, `min_day`, `weight`, and `cost`. Omitted enemy lists use the game's full default progression.

Generation settings include `generation.trees.count` (number or `[min,max]`), `generation.trees.types`, `generation.vegetation.count`, `generation.water.count/day`, ore abundance multipliers, deposits, and animal pairs. Counts of zero disable a component. Ore density scales with mining-region volume and initial players; coal/iron/copper are more common and diamonds are small deep veins. Hotspots concentrate most veins with a scattered remainder. Trees use Minecraft's native tree feature generator with the match seed, collecting proposed changes and validating all blocks before applying the tree. No custom log/leaf shapes are used.

Existing `loot` containers receive modest randomized survival items. A map may opt into the built-in village-house loot table through `generation.loot.vanilla`. Existing animals/resources can be retained. The optional `animals` list schedules passive animals by `type`, `day` and `count`. Water may similarly appear on a later configured day. Maps specifying zero generated essentials must supply them in their world or deliberately schedule them later.

### IV placeholder

The inspected original contains 112 saved chunks, a mostly level clearing at Y=-1, stone from Y=-2 through Y=-11, bedrock at Y=-12, and a rocky perimeter reaching Y=28. It had no water, trees, animals or containers, and its original spawn YAML was not a point list.

The supplied placeholder fixes spawn metadata, defines mining/vegetation/playable regions, provides clustered vanilla tree candidates, and adds a small lake with sugar cane plus a finite deep lava pocket for ordinary obsidian/enchanting progression. An exterior bedrock wall skin reinforces the existing physical enclosure while retaining the interior rocky surface. World spawn Y is corrected to 0. Generated water is disabled because the map supplies the lake. The eventual finished IV slime can replace this asset; review regions, lake exclusion, tree candidates and phantom height if its geometry changes.

`tools/inspect_survival_map.py` reads ASP v13 slime palettes without a server. `tools/prepare_iv_survival_map.py` derives this placeholder from the original and packages `maps/iv.dmap`, preserving unrelated chunk records. It uses Python 3.14's built-in Zstandard support and the upstream ASP format documentation.

## Verification

`check` runs compiler-enforced API boundary checks and existing framework persistence, player-state, item and entity regressions. `:modules:zombie_survival:verifySurvival` checks 30,000 progression scenarios and the balance invariants. `:modules:zombie_survival:integrationPlugin` builds an optional test-only plugin, excluded from the production jar, for local live-server checks with the two clients in `tools/survival-bots.cjs`. Supply `MINEFLAYER_PATH` to use a different installed Mineflayer package. The integration commands check countdown protection, completed native generation, team assignment, start-position retention, death/revival, tool-assisted mining, low-height phantoms and the hostile cap. Load profiling results depend on server hardware and simulation settings.

Verified on 2026-11-27 with an isolated AdvancedSlimePaper 26.2 server, a 2 GB heap, two Mineflayer clients, view distance 5 and simulation distance 4. Live checks passed for completed vanilla trees/ores before countdown, the common team, blocked pregame breaks, chosen start retention, food reservation, death/revival and shared cost growth. A native zombie holding a diamond pickaxe breached terracotta, and an exposed player at Y=4 attracted a phantom. A 60-second late-game pressure scenario reached 80 tracked hostiles, including phantoms, with a one-minute TPS sample of 19.9993 and approximately 5.94 ms average tick time. These are local measurements, not a guarantee for other server hardware or workloads. Full framework checks and all module API boundary checks passed.

`python tools/package_zombie_survival.py` creates `build/zombie-survival-bundle.zip` from the built framework/game jars, IV dmap and this guide. It prepares an installable archive without changing a server installation.

