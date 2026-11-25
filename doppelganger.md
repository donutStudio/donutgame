Implement the game "Doppelganger", inspired by the roblox game Dingus. This is the gameplay (also when coding make the code meaningfully split like creating an object in the game module code called DoppelgangerNpc which stores an underlying GameNpc along with doppelganger data, the main Doppelganger class extending GameModule, and then the DoppelgangerNpcManager class that controls manages and orchestrates NPCS):


When onLoad is called, it will iterate through the points "spawn" of the map and loop back upon reaching the last index to the beginning, where it will teleport a player there, set their spawnpoint there, and spawn a bunch of identical looking DoppelgangerNpcs with the same skin (according to the game config). Both of the teams will have nametags not visible, and the Npcs wont have nametag or description visible. It will be known which players are doppelgangers and which are sheriffs (for example say Donutsforlife11, Raocon, and nqdead are playing, then it will be known that Donutsforlife11 is sheriff, and Raocon and nqdead are doppelganger). All players will be either sheriffs or doppelgangers.

Look through the kit.yml for the sheriff kit and the doppelganger kit, use implementation code similar to the zone wars game module. Here is how the gameplay will be designed:

Both the sheriffs and the doppelgangers are intended to look identical to the NPC townspeople. The goal of the doppelgangers is to blend in with the NPCs and mimic their behaviours, and then kill all the npcs townspeople without getting caught by the sheriff. The sheriff(s)'s goal is to kill all doppelgangers. PvP is on and the npcs can take damage freely too (so you dont have to hold items in your kit to kill people but of course its easier if you do cuz yk they are useful for dealing damage.)

When a doppelganger kills an NPC, they teleport to the NPC's position and their skin will change to assume the skin of the NPC they just killed (essentially "shapeshifting" their identity). Doppelgangers must wait for the specified kill cooldown (kill cooldown does not apply to sheriffs as the thing limiting sheriff power is the strikes while the doppelganger power its the kill cooldown) in config.yml to get another kill (if a doppelganger deals a damage event at any time and their kill cooldown GameTimer is still going the damage event will be cancelled and an actionbar should appear on the doppelganger's screen saying how much time they have left in their kill cooldown.) All NPCs will have 20 hp just like a player and the doppelganger and sheriff will also both have 20 hp. When a doppelganger kills an NPC they will get the glowing effect (no particles) for the time expose_reveal seconds in config.yml. The kill cooldown only starts after successfully killing an NPC, each doppelganger has an independent cooldown, damage is cancelled against all entities while the cooldown is active, projectiles are always attributed to their original attacker, and the cooldown is cleared when the player is eliminated or the game ends. 

For the spectatable players, for all players make both the doppelganger team and the sheriff team spectatable (team item for sheriff will be bow and for doppelgangers a redstone dust) with no individual spectatable players just the team itself spectatable so it has a clickable gui entry which opens a submenu of the players. (look deeply through the codebase and api to understand what this means)

The sheriff will have the resistance 255 status effect no particles for infinite duration. If a sheriff takes any damage (also damage applies to any attempted damage attempt to the sheriff- because they have resistance 255 damage doesn't necessarily mean losing health), a game message "Sheriff <playername> has been revealed!" will show and the sheriff will get the glowing status effect for infinite duration. A sheriff will have a specified amount of strikes in config.yml. If a sheriff kills an innocent townsperson NPC, then they use one of their strikes. If all of the sheriff's strikes are used, the doppelgangers win. If hidden sheriffs in config.yml is false, this sheriff revealing mechanic won't exist and sheriffs will start the game with the glowing status effect. When a sheriff gets revealed through getting damaged by a doppelganger the doppelganger that damaged the sheriff will get slowness 3 for the same expose_reveal time in seconds. If a sheriff kills an innocent (so thus wastes a strike) the sheriff gets the glowing status effect and slowness 3 for that expose_reveal time. If shared_strikes is true in config.yml, then the number of strikes is shared between all sheriffs so if all strikes are exhausted then the sheriffs immediately lose and the doppelgangers win, if it is false then each sheriff will own their strikes individually and exhausing strikes simply just eliminates that sheriff (just kills them with the same lightning/head effect other deaths have and announces with a game message "Sheriff <playername> has wasted their strikes and is now eliminated!" and they become a spectator (which you don't have to explicitly make them a spectator as the death would do that automatically in this api)). A sheriff getting eliminated doesn't automatically make the doppelgangers win its only if all sheriffs get eliminated (which if shared strikes is true then wasting the strikes would make all sheriffs eliminated anyway)

There will be a game_duration in config.yml, which is how long the doppelgangers have to eliminate all the NPCs. If they fail to complete their objective of eliminating all NPCs before the time limit expires then the sheriff wins.

When either a player or an NPC dies, a lightning strike will spawn (the lightning will be purely visual and auditory, so when summoning the lightning bolt it should cancel damage events so the bolt doesn't deal damage and cancel events that cause the lightning bolt to place fire). Then a player head block with its profile/skull owner contents will be placed on the ground where the death occured with a single redstone dust placed next to the head. When a doppelganger dies there's no need to add an extra game message broadcasting it as the death message in the chat would already show up because it is still technically just a normal pvp kill "<doppelganger name> was slain by <sheriff name>".

When a doppelganger is sneaking, the nearest NPC (follow limit 1) will ignore its pathfinding and start following the sneaking player- the nearest npc will be whichever npc was nearest to the doppelganger when it first started sneaking (so one continuos session of holding sneak would just be targetting one npc). It will only search for the nearest NPC within the npc_follow_radius in config.yml, and if during the follow/sneak session the distance between the npc and sneaking player exceeds that radius then the follow will cancel. These are the follow rules:
Situation	Behavior
Player begins sneaking	Select nearest eligible NPC within radius.
NPC already follows another player	Exclude it from selection.
Player stops sneaking	Stop following.
Player exceeds follow radius	Stop following.
Selected NPC dies	End follow session.
Player dies or disconnects	End follow session.
No NPC is nearby when crouching begins	Do not select an NPC until the next crouch session.
Following ends	NPC resumes normal AI.
Player remains sneaking after losing follower	Do not automatically acquire another NPC.

NPCs maintain a configurable following distance of approximately 2 blocks instead of attempting to walk directly into the player.

There will be no collisions (collisions still means damaging entities is allowed but entities will be unable to push one another so will just walk through each other).

Now this is how the NPC ai will work:
There will be certain "job blocks" which the game will scan for around the map, which the NPCs will go toward to do "jobs". When NPCs go and do their jobs they will essentially just idle there for an amount of time (keep it a constant time they spend working according to the npc.work_time in config in seconds). The game will essentially just give the npc controller a game location (more like a list of game locations specifying a path for it to follow a long) where its target job block is- the algorithm will try to avoid multiple npcs doing the same job unless absolutely necessary. Sometimes there is a chance the NPC will just "wander", aka the game will randomly choose a set of points for it to cross along (of varying length from a quite short path to a quite long path) which the NPC will follow to just aimlessly wander. It will determine wander points through a combination of the spawn points and the current positions of all players and npcs at the time the wander function was called. There is also a chance for an npc to just idle aka stand still for 5 to 15 seconds. The game location lists for the paths that the game module code gives will be calculated in such a way to make the round long winded and round and smooth. This is done to make the NPC pathfinding less robotic. Additionally, the passage blocks in the config are there so the doppelganger code prioritizes the NPC to walk along those specific paths (and have doppelganger lower the npc vertical/navigation step height so it prioritizes going through the passage blocks and not just hopping over things like fences). The game code when an npc is near a passage block will automatically update its block state to either open or closed or something so it looks like npcs are opening and closing doors (and once an npc passes through a passage block it will close it and other nearby npcs will attempt to open it again if they are also trying to pass through). Npcs will not be able to sprint or sneak. Prioritize making the NPC movements look as non-robotic as possible so its more natural for a human doppelganger player to try and mimic. This means give them smooth turns (but not TOO smooth, have the turns vary in speed) with a slight bit of random noise or variation in their paths to look more like something a human would follow with maybe occasional path changes in the middle of already following a path in order to simulate humans "changing their mind" but dont have npcs changing their mind be TOO frequent so that it can still make people wonder if thats an npc or a doppelganger which is the intended gameplay gimmick. The skins of the doppelganger NPCs will be exactly the player skins playing the game (so say Donutsforlife11, Raocon, and nqdead are playing the game with three players, with 3 npcs per player, then there will be 3 npcs with a Donutsforlife11 skin (not including the actual player Donutsforlife11 himself), 3 Raocon NPCs, and 3 nqdead npcs)

If in config.yml, doppelgangers_know_each_other is true, then the doppelganger team will have nametags visible to ONLY TEAMMATES (rather than never), will have team glow set to true, and friendly fire set to false (and if false then nametag visibility never, team glow false, and frinedly fire true). The sheriffs_know_each_other config shoudl be similar, if true will have nametags visible to each other, team glow true, and friendly fire false, and those conditions reversed if false.

At each job block, summon a block display entity at that block that is the same block properties as that block (like for example spawning a lectern block display at the exact same block coordinates as a lectern) but lower the block display scale to be (0.7, 0.7, 0.7) so it appears to be perfectly inside the block but aligned to the blocks center and smaller and make the block display glowing through a set glowing flag (as they cant have status effects).

Depending on which team wins give the teams a "VICTORY" or "DEFEAT" title (make it look exactly like how it does in the other game modules) with the subtitle being the win reason, which can either be: ("The Sheriff wasted their strikes!" (which will make "Sheriff" either singular or plural depending on how many there are), "All the townspeople have died!", or "Times up!").

Also add a storage system for saving inventory slots similar to what zone wars has but for the sheriff and doppelganger starting kits (but making sure to separate the kit profiles between the roles of sheriff and doppelganger).

Condition: Winner
All NPC townspeople are dead:	Doppelgangers
All Doppelgangers are eliminated:	Sheriffs
All Sheriffs are eliminated:	Doppelgangers
Shared Sheriff strikes are exhausted:	Doppelgangers
Time expires before all NPCs are killed:	Sheriffs

The game must only end once. If multiple victory conditions are triggered during the same server tick, the implementation should resolve them consistently and avoid broadcasting multiple victory screens or running game cleanup twice.

This is my recommended class split:
Class	Responsibility
Doppelganger	Game lifecycle, teams, combat, win conditions, events and timers.
DoppelgangerNpc	Underlying GameNpc, current activity, destination, skin, follower and reserved job.
DoppelgangerNpcManager	NPC creation, AI orchestration, job discovery and assignment, following behavior and cleanup.
DoppelgangerNpcState	Enum representing the NPC's current activity.
DoppelgangerPlayerData	Strikes, cooldowns, exposure, reveal status and other per-player data.
DoppelgangerPathfinder	Path generation, smoothing, passage preferences and navigation utilities.

Here is an NPC state machine:
public enum DoppelgangerNpcState {
    IDLE,
    WANDERING,
    TRAVELING_TO_JOB,
    WORKING,
    FOLLOWING_PLAYER,
    DEAD
}
This would prevent problems such as an NPC attempting to follow a player while another scheduled task tells it to walk toward a crafting table.

Whenever an NPC changes states, its previous navigation instructions and pending state-specific timers should be cancelled.
8. Your pathfinding instructions are good conceptually, but technically vague
This is the weakest part of your prompt.

Phrases such as:
Make the route long winded and round and smooth.

Communicate the desired outcome, but not how the implementation should achieve it. A coding agent could interpret that as adding unnecessary waypoints, resulting in worse movement than before.

I would distinguish four components of NPC navigation.
Component	Desired behavior
Destination selection	Determine where the NPC wants to go.
Pathfinding	Calculate a valid, traversable route.
Path smoothing	Remove unnecessary sharp turns and redundant waypoints.
Movement variation	Introduce subtle, human-like differences in movement.

These are separate problems.
Path smoothing
I would add the following instruction:
Generate valid traversable paths before applying movement smoothing. Remove unnecessary intermediate waypoints where a direct traversable route exists. Smooth directional transitions without allowing NPCs to clip through walls, walk over unsupported terrain, or bypass collision geometry. Any random path variation must preserve navigability.

Rotation
NPCs shouldn't instantly snap toward their next waypoint, but they also shouldn't rotate at a perfectly consistent speed.

Specify variable head and body rotation speeds, occasional independent head movement, and slightly different rotation behavior between NPCs.
Wandering
Using player positions and NPC positions as potential wandering destinations is a clever idea because those positions are likely to be within accessible parts of the map.

However, I would specify that those positions are captured as snapshots rather than continuously updated. Otherwise, NPCs could unintentionally start following moving players.
Path changes
Give NPCs a configurable, relatively low probability of reconsidering their destination while traveling.

Avoid choosing a new destination every few ticks. Frequent changes would look more robotic, not less.
9. Passage blocks require coordinated handling
The door-opening mechanic is a good addition. It makes NPCs capable of moving throughout the map in ways that resemble human players.

However, your current instructions could cause two NPCs to repeatedly open and close the same door while attempting to pass through it.

I would specify:
- Only interact with a passage block when it is relevant to the NPC's current path.
- Open the passage before the NPC attempts to walk through it.
- Keep the passage open while another NPC is actively traversing it.
- Close it shortly after all relevant NPCs have passed.
- Avoid toggling its state every navigation tick.
- Restore modified passage blocks during game cleanup where required.
Also, passage blocks should be treated according to their actual block properties. Doors, fence gates and trapdoors do not necessarily have identical navigation behavior.
10. Define job reservation behavior
You mentioned avoiding multiple NPCs doing the same job unless absolutely necessary. This is good, but it should be formalized.

For example:
1. An NPC selects an unreserved reachable job.
2. The NPC reserves the job before traveling.
3. Other NPCs prioritize unreserved jobs.
4. The NPC travels to the job and works for the configured duration.
5. The reservation is released when the NPC finishes working, dies, abandons the path, or begins following a Doppelganger.
Without reservations, several NPCs could independently choose the same available job before any of them arrive.

Also ensure that the actual destination is a valid standing location adjacent to the job block, rather than inside the block itself.
11. Make the job block displays meaningful
I like the idea of highlighting job blocks because it helps players understand where NPCs are likely to go.

However, I would clarify who can see the glowing displays.
Visibility	Gameplay consequence
Everyone	Both teams understand NPC destinations.
Doppelgangers only	Doppelgangers receive help mimicking NPC routines.
Sheriffs only	Sheriffs receive help recognizing legitimate behavior.

I would make them visible to everyone initially. It keeps the information symmetrical and allows both teams to use job blocks for deception.

You should also mention that scaling a block display to 0.7 does not automatically center it. Assuming the default block origin and no other transformations, a translation of (0.15, 0.15, 0.15) would center the scaled display within the original block.

All display entities should be removed when the game ends.
12. Death effects need placement rules
The lightning, player head, and redstone dust are good for the game's atmosphere. They also provide lasting evidence of where killings occurred.

There are some edge cases worth handling, however.
Situation	Expected behavior
Entity dies in midair	Find suitable ground below it.
Entity dies inside an occupied block	Find a nearby valid placement location.
Entity dies next to a job block	Do not overwrite the job block.
Another death occurs in the same location	Avoid overwriting previous death markers.
No valid redstone placement exists	Skip the redstone placement.
Game ends	Remove or restore all temporary death markers.

For lightning, use the existing API's visual-only lightning functionality if available rather than creating damaging lightning and manually cancelling every potential side effect.
13. Add a game lifecycle and cleanup section
This is probably the biggest missing technical section in your instructions.

You've specified how the game starts and how gameplay works, but not how all its temporary resources are removed.

The implementation needs to clean up NPCs, block displays, death markers, timers, job reservations, navigation tasks, temporary player effects, collision changes, and any modified blocks.

Otherwise, playing multiple rounds consecutively could result in increasingly strange behavior or resource leaks.

I would explicitly require that no scheduled NPC behavior continues after the game has ended.
Do not overengineer the NPC intelligence. The NPCs aren't supposed to be intelligent autonomous agents. They're supposed to behave convincingly enough that human players can imitate them and Sheriffs cannot immediately distinguish them.