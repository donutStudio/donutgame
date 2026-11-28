# Donutgame module API

Import `com.donutsforlife11.donutgame.api.game.GameModule` for the module contract. A `GameModule` owns one `GameWorld` and its managers. Lifecycle transitions and resource cleanup live in the internal `ModuleRuntime`; module code only implements hooks and uses scoped capabilities. Use Donutgame objects for live players, entities, blocks, worlds, and teams. Paper values such as `Material`, `Sound`, and `Vector` are available; `ItemStack` interoperability copies the stack. The module compiler check uses resolved Java types, including nested generics. It is an API boundary within this build, not a JVM sandbox.

A worldless `GameLocation` resolves against the receiving operation's world. Once bound, it cannot be rebound to another world and becomes stale when the map is replaced. Reacquire points, regions, and blocks from `game.world()` after a reload. Registered players can carry their playing state through replacement; entity and NPC handles belong to a single world generation. Ordinary entity identity uses the world, generation, and UUID; events reuse the registered player or NPC when available.

`teleport(GameLocation)` validates scope and uses [Paper's asynchronous teleport](https://docs.papermc.io/paper/dev/entity-teleport/). Handle the returned future without blocking the server thread.

Use `@GameEventHandler` on a method accepting `GameEvent<PaperEventType>`, and register external handler objects with `registerGameEventHandlers(target)`. Paper event classes are type tokens. The supported families and participant rules are in `GameEventRegistrar`; unlisted events do not dispatch. Event views are valid only during the handler. Generated event methods check the wrapped event at runtime. Java exposes the same methods on each GameEvent type, so a method called on an unsupported event throws. Location writes must stay in the owning world. Death cleanup receives the owned victim; a foreign killer is omitted.

To add a Paper delegate, list its method name under the relevant Paper type in `PaperFacadeGenerateTask`. The build discovers supported signatures on pinned Paper, wraps entities, blocks, and locations, and maps supported lists to scoped snapshots. Use an explicit delegate body for custom behavior such as copying mutable vectors or keeping world updates quiet. Player state overrides stay in the handwritten API. Run with JDK 25. `checkModuleApiBoundary` validates examples and compilation fixtures.

Root build conventions supply the framework/Paper dependencies, Java 25 compilation and API boundary checks to every Java module. `assemble`, `build`, and direct jar tasks keep archives in each project's `build/libs` and copy the deployable archive into the root `jars/` directory. The root export is the shaded plugin jar. Copies replace existing files, including when archives themselves are up to date.

Map loads, resets and schematic placements share a per-game operation queue. Await the returned future before using a placement. Lifecycle and teleport continuations return to the server thread. Joining through commands, server locking and initial loading uses the same membership transfer policy.

**GameModule**
```java
void beforeLoad() // Runs before onLoad() is called. If not overridden, this just defaults to placing a map according to the game's config
void onLoad() // Runs after the game is loaded
void onStart() // Runs when the game first starts
protected CompletableFuture<Void> unload() // Unloads the game module
void onReload() // Runs after the map resets when the module reloads
void onUnload() // Runs when the game unloads
GameData data() // Returns the module's data
GameStorage storage() // Returns the module's storage
Path directory() // Returns modules/<game id>/, shared by instances of this game
MapManager mapManager() // Returns the module's map manager
UIManager uiManager() // Returns the module's UI Manager
PlayerManager playerManager() // Returns the module's player manager
TimeManager timeManager() // Returns the module's time manager
TeamManager teamManager() // Returns the module's team manager
BorderManager borderManager() // Returns the module's border manager
GameWorld world() // Returns this module's active world
```

## MAP SYSTEM

**MapManager**
```java
GameMap mapFromId(String id) // Reads a map object from a registered map id without loading it as the active world
CompletableFuture<GameMap> load(String id) // Loads a copy of a world-based map from an id into the module's single active GameWorld
CompletableFuture<GameMap> load(GameMap map) // Loads a copy of a world-based template GameMap into the module's single active GameWorld
CompletableFuture<GameMap> place(String id, GameLocation location, MapRotation rotation) // Places a copy of a schematic-based map from an id into the world at a rotation, completes when loaded/ready
CompletableFuture<GameMap> place(GameMap map, GameLocation location, MapRotation rotation) // Similar to above but can specify a rotation too
CompletableFuture<GameMap> resetMap() // Reloads a fresh copy of the current map
CompletableFuture<GameMap> whenReady() // Returns the pending map load, or the current map if ready
GameMap map() // Returns the current active map
```
**GameMap**
```java
String id() // Returns map id
String name() // Returns map display name
List<String> tags() // Returns map tags
Map<String, List<GameLocation>> getPoints() // Returns raw map point data
Map<String, List<GameRegion>> getRegions() // Returns raw map region data
Map<String, Object> metadata() // Returns custom map.yml data from non-reserved keys
Object metadata(String key) // Returns one custom metadata value
Map<String, GameMap> submaps() // Returns embedded submaps by id
GameMap getSubmap(String id) // Returns one embedded submap
GameWorld world() // Returns the world this map was placed into, or null (or the world contained by this map as well if its world backed)
GameLocation origin() // Returns placement origin, or null (a world map is 0, 0)
MapRotation rotation() // Returns placement rotation (a world map is DEG_0)
List<GameLocation> getPoints(String name) // Returns all transformed locations under that point name
GameLocation getPoint(String name) // Returns first transformed location under that point name
List<GameRegion> getRegions(String name) // Returns all transformed regions under that region name
GameRegion getRegion(String name) // Returns first transformed region under that region name
```
**GameWorld**
```java
GameLocation getSpawnLocation() // Returns the world spawn location (the default location where players respawn if they do not have a respawn point, and the default place they go to when getting teleported to the world for the first time)
void setSpawnLocation(GameLocation spawn) // Sets the world spawn location
Map<String, List<GameLocation>> getPoints() // Returns raw map point data
Map<String, List<GameRegion>> getRegions() // Returns raw map region data
List<GameLocation> getPoints(String name) // Returns all named world points under that specified point name
GameLocation getPoint(String name) // Returns first index of named points under that specified point name
List<GameRegion> getRegions(String name) // Returns all named world regions under that specified region name
GameRegion getRegion(String name) // Returns first index of named points under that specified region name
void addPoint(String name, GameLocation location) // Adds a new named point to the map at that location
void removePoint(String name, GameLocation location) // Removes a named point of specified name at specified location
void addRegion(String name, GameRegion region) // Adds a new named region occupying specified region
void removeRegion(String name, GameRegion region) // Removes a named region of specified name that occupies specified region
boolean regionContainsPos(String regionName, GameLocation location) // Returns whether or not specified location is within any region under specified name
GameWorldGamerules gamerules() // Returns this GameWorld's gamerules object
void setTime(long time) // Sets the time of the GameWorld
long getTime() // Returns the current time of the GameWorld
enum GameWeather { CLEAR, RAIN, THUNDER } // Basic state for the GameWorld's weather
void setWeather(GameWeather weather) // Sets the weather or the GameWorld
GameWeather weather() // Returns the weather of the GameWorld
void setDifficulty(Difficulty difficulty) // Sets the difficulty of the world
Difficulty getDifficulty() // Returns the GameWorld's difficulty
void setHungerEnabled(boolean enabled) // Sets whether or not the mechanic of hunger and saturation is enabled in the GameWorld
boolean hungerEnabled() // Returns whether or not hunger is enabled
// Block management (more may be added in future)
void setBlock(GameLocation location, Material material) // Sets a block at a location
void setBlock(GameLocation location, GameBlockType block) // Sets a block at a location
void setBlock(GameLocation location, BlockData blockData) // Sets a block at a location
GameBlock blockAt(GameLocation location) // Returns a block wrapper at a location
void fill(GameRegion region, Material material) // Fills a region
void fill(GameRegion region, GameBlockType block) // Fills a region
void fill(GameRegion region, BlockData blockData) // Fills a region
void replace(GameRegion region, Material from, Material to) // Replaces blocks with exactly matching block data
void replace(GameRegion region, GameBlockType from, GameBlockType to) // Replaces blocks with exactly matching block data
void replace(GameRegion region, BlockData from, BlockData to) // Replaces blocks with exactly matching block data
// Entity management
GameEntity summon(GameLocation location, GameEntityType type) // Spawns an entity in this game
GameNpc newNpc(GameLocation location) // Spawns a new NPC at a location with a default profile/skin
GameNpc newNpc(GameLocation location, PlayerProfile profile) // Spawns a new NPC but with a profile emulating that of a player
GameNpc newNpc(GameLocation location, GamePlayer player) // Similar to above but automatically populates a profile based on a GamePlayer
```
**GameWorldGamerules**
```java
// Methods will dynamically be generated whenever the API builds, using Paper. It will read the gamerules registry, convert the gamerule ids to camelCase.
// If a method returns void and takes in a parameter, like for example void testGamerule(boolean enabled), it is a setter and sets that gamerule
// If a method does not return void and does not take in a parameter, like for example boolean testGamerule(), it is a getter and gets that gamerule's value
```
**GameRegion**
```java
GameRegion(GameLocation min, GameLocation max) // Creates a bounded region from two corners
GameLocation min() // Returns minimum corner
GameLocation max() // Returns maximum corner
GameLocation center() // Returns region center
boolean contains(GameLocation location) // Returns whether the location is inside the region
double sizeX() // Returns region width
double sizeY() // Returns region height
double sizeZ() // Returns region depth
double volume() // Returns sizeX * sizeY * sizeZ
```
**GameLocation**
```java
GameLocation() // Constructs new empty game location at 0, 0, 0 with pitch 0 and yaw 0
GameLocation(double x, double y, double z) // Similar to above but with an x y and z position
GameLocation(double x, double y, double z, double yaw, double pitch) // Similar to above but with a yaw and pitch
GameLocation(GameWorld world, double x, double y, double z) // Creates a location in a world
GameLocation(GameWorld world, double x, double y, double z, float yaw, float pitch) // Similar to above but with yaw and pitch
GameWorld world() // Returns the location's world, or null if unbound
GameLocation inWorld(GameWorld world) // Returns a copy bound to a world
double x() // Returns x position
double y() // Returns y position
double z() // Returns z position
float yaw() // Returns yaw
float pitch() // Returns pitch
int blockX() // Returns integer/block grid bound x position
int blockY() // Returns integer/block grid bound y position
int blockZ() // Returns integer/block grid bound z position
```
**MapRotation**
```java
DEG_0
DEG_90
DEG_180
DEG_270
int degrees() // Returns rotation in degrees
static MapRotation fromDegrees(int degrees) // Returns rotation from 0, 90, 180, or 270 degrees (clamped to nearest multiple of 90)
```

## TIME SYSTEM
**TimeManager**
```java
GameTimer newTimer() // Returns and doesn't start a new GameTimer with no max limit
GameTimer newTimer(int ticks) // Returns and doesn't start a new GameTimer with specified max time
void cancelAll() // Cancells all active GameTimers owned by the TimeManager
```
**GameTimer**
```java
GameTimer start() // Starts the timer
boolean isStarted() // Returns whether or not the timer is started
GameTimer setMaxTicks(int ticks) // Sets the max ticks of a timer, can even be called while a timer is running. Setting it to GameTimer.UNLIMITED makes it no max limit (setting the max ticks to a value equal to or below the elapsed ticks will naturally call onFinish)
int maxTicks() // Returns the maxTicks of a timer (returns -1 if unlimited, which is also the value of GameTimer.UNLIMITED)
GameTimer pause() // Pauses the timer
GameTimer resume() // Resumes the timer
boolean isPaused() // Returns whether or not the timer is paused
void cancel() // Cancels the timer
boolean isCancelled() // Returns whether or not the timer is cancelled
int elapsedTicks() // Returns elapsed ticks of the timer
double elapsedSeconds() // Calculates and returns elapsed seconds of the timer
int remainingTicks() // Returns remaining ticks of the timer (-1 if unlimited)
double remainingSeconds() // Calculates and returns remaining seconds of the timer
GameTimer onTick(Consumer<GameTimer> action) // Runs action every 1 tick of the timer, including the first tick 0
GameTimer onTick(int interval, Consumer<GameTimer> action) // Runs action every interval ticks, including 0
GameTimer onFinish(Consumer<GameTimer> action) // Runs action upon the timer finishing by reaching or surpassing its max ticks
boolean isFinished() // Returns whether or not the timer is finished
```

## UI SYSTEM
**UIManager**
```java
void title(GamePlayer player, Component title) // Shows a title on one player's screen
void title(Collection<GamePlayer> players, Component title) // Shows a title on players' screens
void subtitle(GamePlayer player, Component subtitle) // Shows a subtitle on one player's screen (uses packet tracking so it can display even when no title is currently visible)
void subtitle(Collection<GamePlayer> players, Component subtitle) // Shows a subtitle on players' screens
void actionbar(GamePlayer player, Component actionbar) // Shows an actionbar on one player's screen
void actionbar(Collection<GamePlayer> players, Component actionbar) // Shows an actionbar on players' screens
void chat(GamePlayer player, Component message) // Sends a chat message to one player
void chat(Collection<GamePlayer> players, Component message) // Sends a chat message to players
void gameMessage(GamePlayer player, Component message) // Sends a formatted "game message" to one player's chat
void gameMessage(Collection<GamePlayer> players, Component message) // Sends a formatted "game message" to players' chat
void playSound(GamePlayer player, GameSound sound) // Plays a sound for one player
void playSound(Collection<GamePlayer> players, GameSound sound) // Plays a sound for players
GameSidebar newSidebar() // Creates a new sidebar
List<GameSidebar> sidebars() // Returns active sidebars
```
**GameSound**
```java
static GameSound of(Sound sound) // Creates a sound with default MASTER category, player location, 1 volume, 1 pitch, and 0 min volume
GameSound category(SoundCategory category) // Returns a copy using the specified sound category
GameSound location(GameLocation location) // Returns a copy using the specified location; null uses the receiving player's current location
GameSound volume(float volume) // Returns a copy using the specified volume
GameSound pitch(float pitch) // Returns a copy using the specified pitch
```
**GameSidebar**
```java
GameSidebar setViewers(Collection<GamePlayer> viewers) // Sets the viewers of the sidebar (by default a sidebar's viewers is supplied from the module's playerManager.getPlayers())
GameSidebar setViewers(Supplier<Collection<GamePlayer>> viewers) // Sets the viewers similar to above but explicitly supplying it
GameSidebar setTitle(Component title) // Sets the title of the sidebar (by default it uses the game's name in gold and bold)
GameSidebar setTitle(Supplier<Component> title) // Similar to above but supplies it
GameSidebar addEntry(SidebarEntry entry) // Adds a sidebar entry to the end sidebar
GameSidebar insertEntry(int index, SidebarEntry entry) // Inserts an entry to a certain position in the sidebar
GameSidebar setEntry(int index, SidebarEntry entry) // Replaces an index of the sidebar entries to a different entry
GameSidebar replaceEntry(SidebarEntry oldEntry, SidebarEntry newEntry) // Replaces first instance of specified entry with a different one
GameSidebar removeEntry(SidebarEntry entry) // Removes first instance of specified entry from the sidebar
GameSidebar removeEntry(int index) // Removes entry from sidebar based on an index
List<SidebarEntry> entries() // Returns the sidebar entries
GameSidebar show() // Shows the sidebar to its viewers, replacing existing sidebars they may have on their screen
GameSidebar hide() // Hides the sidebar from its viewers
boolean visible() // Returns whether or not the sidebar is shown to its viewers
GameSidebar setRefreshInterval(int ticks) // Sets the sidebar refresh interval, defaults to 10 ticks, 0 to disable auto refreshing
GameSidebar refresh() // Refreshes the sidebar manually
```
**SidebarEntry**
```java
// These static factory methods return SidebarEntries with certain formatting constraints
static SidebarEntry blank() // Blank line
static SidebarEntry custom(Component component) // Global non-labeled component
static SidebarEntry custom(Supplier<Component> component) // Global non-labeled supplied component
static SidebarEntry custom(Function<GamePlayer, Component> component) // Player specific non-labeled component
static SidebarEntry integer(String label, int value) // Global integer
static SidebarEntry integer(String label, IntSupplier value) // Global supplied integer
static SidebarEntry integer(String label, Function<GamePlayer, Integer> value) // Player specific component
static SidebarEntry fraction(String label, int numerator, int denominator) // Global fraction
static SidebarEntry fraction(String label, IntSupplier numerator, IntSupplier denominator) // Global supplied fraction
static SidebarEntry fraction(String label, Function<GamePlayer, Integer> numerator, Function<GamePlayer, Integer> denominator) // Player specific fraction
static SidebarEntry time(String label, int ticks) // Global time
static SidebarEntry time(String label, IntSupplier ticks) // Global supplied time
static SidebarEntry time(String label, Function<GamePlayer, Integer> time) // Player specific time
static SidebarEntry component(String label, Component component) // Global component
static SidebarEntry component(String label, Function<GamePlayer, Component> component) // Player specific component
SidebarEntry setLabel(String label) // Sets (or adds if it doesn't exist) label on the sidebar entry
SidebarEntry setLabel(Supplier<String> label) // Similar to above but supplies it
SidebarEntry setLabel(Function<GamePlayer, String> label) // Similar to above but makes it player specific
SidebarEntry removeLabel() // Removes this entry's label, thus giving it no label
String label() // Returns the sidebar's label
```

## ENTITIES
**GameItem**
```java
GameItem(Material material) // Wraps a new item of a material
GameItem(ItemStack item) // Wraps a copy of a Bukkit item stack
static GameItem of(Material material) // Creates a new GameItem
static GameItem from(ItemStack item) // Wraps a Bukkit item stack, returning null for null
Material getType() // Returns the item's material
int getAmount() // Returns the item amount
void setAmount(int amount) // Sets the item amount
boolean editMeta(Consumer<? super ItemMeta> editor) // Edits the item's metadata
boolean isSimilar(GameItem other) // Checks whether two items are similar
ItemStack copyBukkitItem() // Returns a cloned Bukkit item stack
void setType(Material type) // Changes the item's material
ItemMeta getItemMeta() // Returns the item's metadata
boolean setItemMeta(ItemMeta itemMeta) // Sets the item's metadata
<T> T getData(DataComponentType.Valued<T> type) // Reads a Paper data component
<T> void setData(DataComponentType.Valued<T> type, T value) // Sets a Paper data component
<T> void setData(DataComponentType.Valued<T> type, DataComponentBuilder<T> valueBuilder) // Sets a Paper data component using a builder
void setData(DataComponentType.NonValued type) // Sets a Paper marker component
void unsetData(DataComponentType type) // Removes a Paper data component
```
**GameItemComponent / GameItemComponents**
```java
record GameItemComponent<T>(NamespacedKey key, PersistentDataType<?, T> type)
GameItemComponents.SPECTATOR_MENU // Marks an item as opening the spectator teleport menu for spectators on right click
GameItemComponents.INFINITE_BUILD // Replenishes placed blocks and defaults max stack size to 65 when no max-stack override exists
GameItemComponents.TEAM_SYNC // Recolors the item to the holder's team, then removes itself from the item
GameItemComponents.AUTO_IGNITE // Stores an auto-ignite fuse in ticks for explosive spawn/use or block-placement TNT behavior
// These custom data methods are on GameItem
T getData(GameItemComponent<T> component) // Reads custom plugin-owned item data from PDC
void setData(GameItemComponent<T> component, T value) // Stores custom plugin-owned item data
void removeData(GameItemComponent<?> component) // Removes custom plugin-owned item data
```
**GameEntityBase**
```java
CompletableFuture<Boolean> teleport(GameLocation location) // Teleports this entity to a game location
void remove() // Removes the entity
GameLocation getLocation() // Returns the entity's location
GameWorld world() // Returns the entity's GameWorld
void setRotation(float yaw, float pitch) // Immediately sets the NPC's rotation
void setRotation(float yaw, float pitch, int ticks) // Sets the NPC's rotation over time
void setRotationTowards(GameLocation location) // Immediately rotates the NPC immediately towards a location
void setRotationTowards(GameLocation location, int ticks) // Rotates the NPC towards a location over time
// Health and damage
void setHealth(double health) // Sets the entity's health (clamped to its max health)
void heal() // Heals the entity to its max health
void heal(float amount) // Heals the entity by a certain amount
void damage(double amount) // Damages the entity by a certain amount with the generic damage type
double getHealth() // Returns the entity's current health
void kill() // Kills the entity (of course death behaves a bit different for players and entities though)
boolean isDead() // Returns whether or not the entity is dead
// Common entity config
void swingMainHand() // Swings the mainhand of the entity if applicable, behaving similar to vanilla /swing
void swingOffHand() // Swings the offhand of the entity if applicable, behaving similar to vanilla /swing
void setVelocity(Vector velocity) // Sets the entity's velocity
Vector getVelocity() // Returns the entity's velocity
void customName(Component name) // Sets a custom name for the entity
void setCustomNameVisible(boolean visible) // Sets if the custom name is visible or not
Component customName() // Returns the entity's custom name
boolean isCustomNameVisible() // Returns whether or not the entity's custom name is visible
void setInvulnerable(boolean invulnerable) // Sets if the entity is invulnerable or not
boolean isInvulnerable() // Returns whether or not the entity is invulnerable
void setInvisible(boolean invisible) // Sets if the entity is invisible or not
boolean isInvisible() // Returns whether or not the entity is invisible
void setGravity(boolean gravity) // Sets whether the entity has gravity
boolean hasGravity() // Returns whether the entity has gravity
void setSilent(boolean silent) // Sets whether or not the entity is silent
boolean isSilent() // Returns whether or not the entity is silent
void setFireTicks(int ticks) // Sets the fire ticks of the entity
int getFireTicks() // Returns the fire ticks on the entity
// Glowing
boolean setGlowing(boolean glowing) // Sets whether or not the entity is glowing (just plain old glowing, visible to everyone)
boolean setGlowing(boolean glowing, Collection<GamePlayer> viewers) // Sets whether or not the entity is glowing and who can see the glow
boolean setGlowing(boolean glowing, Supplier<Collection<GamePlayer>> viewers) // Similar to above but supplies who can see the glowing
void setGlowColor(NamedTextColor color) // Normal glowing syncs to the team color as in vanilla, running this overrides it with a custom glow color
// Effects
void addEffect(PotionEffectType effect, int ticks, int amplifier) // Adds a potion effect to an entity with an amplifier
void addEffect(PotionEffectType effect, int ticks, int amplifier, boolean hideParticles) // Similar to above but hides particles, similar to the the true/false at the end of vanilla /effect
boolean addPotionEffect(PotionEffect effect) // Adds a potion effect you have to construct to the entity
void clearActivePotionEffects() // Clears all effects of the entity
void removePotionEffect(PotionEffectType effect) // Clears instances of this specific potion effect type on the entity
boolean hasPotionEffect(PotionEffectType effect) // Returns whether or not the entity has this effect type
List<PotionEffect> getActivePotionEffects() // Returns all active effects on the entity
// Attributes
void setAttributeBase(Attribute attribute, double value) // Sets the attribute base of an entity
void resetAttributeBase(Attribute attribute) // Resets the base value of that attribute to its default for that entity
double attributeBase(Attribute attribute) // Returns the value of that attribute's base on the entity
void addModifier(Attribute attribute, AttributeModifier modifier) // Adds an attribute modifier
void removeModifier(Attribute attribute, AttributeModifier modifier) // Removes an attribute modifier
double attributeModifierValue(Attribute attribute, AttributeModifier modifier) // Gets the value of an attribute modifier
List<AttributeModifier> attributeModifiers(Attribute attribute) // Returns all modifiers present for that attribute
double attributeValue(Attribute attribute) // Returns the calculated attribute value for this entity, including base and all modifiers present
// Items (more may be added in future)
void setItem(EquipmentSlot slot, GameItemType item) // Sets an item in the specified slot like /item replace
void setItem(EquipmentSlot slot, GameItem item) // Similar to above but takes in a GameItem
void clearItems() // Clears all items in all slots of the entity (and inventory as well if its a player)
void clearItems(GameItem item) // Clears items similar to the given item
GameItem getItem(EquipmentSlot slot) // Returns an item from an equipment slot
```
**GameEntity** (implements GameEntityBase)
```java
UUID uuid() // Returns the entity's UUID
```
**GameNpc** (has all the same applicable methods as GameEntity and GameEntityBase)
```java
void setProfile(PlayerProfile profile) // Sets the entity's profile from a player profile
PlayerProfile profile() // Returns the NPC's profile
void setDescription(Component description) // Sets the mannequin's description
void setDescriptionVisible(boolean visible) // Shows or hides the mannequins description, hidden by default
Component description() // Returns the mannequin's description
void setImmovable(boolean immovable) // Sets whether or not the NPC cannot physically move (does not affect interaction)
boolean isImmovable() // Returns whether or not the NPC is immovable
void setSneaking(boolean sneaking) // Sets whether or not the NPC is sneaking
boolean isSneaking() // Returns whether or not the NPC is sneaking
void setSprinting(boolean sprinting) // Sets whether or not the NPC is sprinting
boolean isSprinting() // Returns whether or not the NPC is sprinting
void jump() // Makes the NPC jump
void onInteract(Consumer<GamePlayer> action) // Runs an action when the player interacts with (right clicks) the NPC
void onAttack(Consumer<GamePlayer> action) // Runs an action when the player attacks/swings at the NPC (regardless of if any damage was actually taken/invulnerability)
void setInteractionCooldown(int ticks) // Sets a cooldown for running actions on NPC interaction
void setAttackCooldown(int ticks) // Similar to above but for attack interactions
int interactionCooldown() // Returns interaction cooldown
int attackCooldown() // Returns attack cooldown
GameNpcController controller() // Returns this NPC's controller
```
**GameNpcController**
```java
// Every call to a navigate function like moveTo or follow overwrites previous ongoing navigation attempts, navigation insta fails if the npc is immovable
void moveTo(GameLocation location) // Makes the NPC attempt to walk/sprint (if its sprinting) directly towards the location's direction until it reaches it. For navigation assume speed to be based on the movement speed attribute of the NPC, which will be tuned by default to match players exactly, and the exact way the NPCs move and the physics should mimic that of a real player exactly
void moveAlong(List<GameLocation> locations) // Similar to above but makes it move along an ordered list of paths, completing navigation attempt upon finishing the path
void follow(Supplier<GameLocation> location) // Makes the NPC continuously attempt to move towards a location, even after it's reached it- like if it is at the supplied location the NPC is idle, but if that location changes it will automatically continue pursuing it, recalculating paths when necessary. Navigation attempts complete once the NPC arrives at its target, and new attempts start once the target is a sufficient distance based on arrival distance
void follow(GameEntityBase entity) // Similar to above but takes in an entity's location instead of directly supplying a location
void setArrivalDistance(double range) // Sets a minimum distance from a target for an NPC to consider itself having arrived. This also affects how far the target needs to be to start a new navigation attempt for following behaviour
void setNavigationRange(double range) // Sets a maximum distance from a follow target past which the NPC will not navigate to the the target
double arrivalDistance() // Returns the arrival distance
double navigationRange() // Returns the navigation range
void cancelNavigation() // Cancels current navigation attempt, including follows, without reporting it as a failure
void pause() // Pauses the NPC's navigation instantaneously, even pausing navigation timeouts
void resume() // Resumes the NPC's navigation, including any ongoing attempts that were happening before it was paused
boolean isPaused() // Returns whether or not navigation is paused
void setNavigationTimeout(int ticks) // Sets the time it takes for an NPC to give up on its navigation attempt if it cannot reach its target and gives up. Setting to -1 disables the timeout
int navigationTimeout() // Returns the NPC's current navigation timeout
boolean isNavigating() // Returns whether or not the NPC is undergoing an active navigation attempt
GameLocation navigationTarget() // Returns the current navigation target
void onNavigationSuccess(Consumer<GameNpc> action) // Runs when a navigation attempt successfully completes
void onNavigationFail(Consumer<GameNpc> action) // Runs when a navigation attempt fails or times out
void setVerticalTolerance(double height) // Sets tolerance of NPC for verticality in its current navigation path- the height is how high it will attempt to vertically move, up say things like stairs or jumping up blocks. Defaults to 1.0, meaning that the maximum height of blocks it will try to vertically traverse (like through jumping) over when navigating is 1 block high- so if its 1.5 blocks high it won't try to jump over it. Setting to zero will essentially disable vertical navigation attempts. Not just jumping every time, but rather taking into account the geometry of the vertical obstructor on its path
double verticalTolerance() // Returns vertical tolerance
// AI pathfinding
List<GameLocation> findPath(GameLocation location) // Calculates and returns a traversable list of game locations along a path to a location, avoiding obstacles and blocks it can't stand on/be over, without actually moving the NPC (the output of this can be used to pass into moveAlong). This also takes vertical tolerance into account. Obstacles could have some default values under the hood
void pathfindTo(GameLocation location) // Similar to above but instead of just returning a list of positions without moving it, it moves it to the specified location like moveTo but using a calculated path directly
void pathfindFollowing(Supplier<GameLocation> location) // Similar to above where it uses AI pathfinding but is analoguous to follow instead of moveTo
void pathfindFollowing(GameEntityBase entity) // Similar to above but analoguous to the entity overload for follow function
PathfindSettings pathfindSettings() // Returns the NPC's pathfinding settings
```
**PathfindSettings**
```java
void setRadius(double radius) // Sets the max radius for the below AI pathfinding functions (default 32)
double radius() // Returns the pathfinding radius
void addCrossableBlocks(GameBlockType... blocks) // Explicitly adds certain blocks that are not treated as obstacles (won't throw if something is already on the list, assume similar behaviour for others)
void addCrossableBlocks(Collection<GameBlockType> blocks) // Similar to above but with a data structure
void removeCrossableBlocks(GameBlockType... blocks) // Explictly removes blocks that should not be treated as obstacles from crossable blocks list
void removeCrossableBlocks(Collection<GameBlockType> blocks) // Similar to above but with a data structure
void addWalkableBlocks(GameBlockType... blocks) // Explicitly adds certain blocks that are considered able to be safely stood on or walked over by the NPC (by default the whitelist would be most blocks except stuff like air, lava, etc)
void addWalkableBlocks(Collection<GameBlockType> blocks) // Similar to above but with a data structure
void removeWalkableBlocks(GameBlockType... blocks) // Explicitly removes blocks that are considered unable to be safely stood on or walked over by the NPC from walkable blocks
void removeWalkableBlocks(Collection<GameBlockType> blocks) // Similar to above but with a data structure
Collection<GameBlockType> crossableBlocks() // Returns list of WHITELISTED crossable blocks (including blocks crossable by default)
Collection<GameBlockType> walkableBlocks() // Returns list of WHITELISTED walkable blocks (including blocks walkable by default)
void addCrossableTags(TagKey<BlockType>... tags) // Adds all blocks from Paper registry tags, including custom datapack tags
void removeCrossableTags(TagKey<BlockType>... tags) // Removes all blocks from those tags
void addWalkableTags(TagKey<BlockType>... tags) // Adds all supports from those tags
void removeWalkableTags(TagKey<BlockType>... tags) // Removes all supports from those tags
```

## PLAYER SYSTEM
**PlayerManager**
```java
GamePlayer getPlayer(UUID uuid) // Returns an owned player by UUID, or null
Collection<GamePlayer> getPlayers() // Returns all GamePlayers owned by the game, including offline players
Collection<GamePlayer> getOnlinePlayers() // Returns only online GamePlayers owned by the game
Collection<GamePlayer> getSpectators() // Returns all spectating GamePlayers owned by the game
Collection<GamePlayer> getNonSpectators() // Returns all non spectating GamePlayers owned by the game
```
**GamePlayer** (implements GameEntityBase)
```java
UUID uuid() // Returns the player's bukkit UUID
// Spectator stuff
void setSpectator(boolean spectator) // Sets the player to a spectator or not at their current location (so for example if this is called in an event when a player dies, the player would become a spectator at the location where they died)
void setSpectator(boolean spectator, GameLocation location) // Sets the player to a spectator at the specified location (as in immediately teleporting them to that location once they change from a non spectator to a spectator or vice versa)
boolean isSpectator() // Returns whether or not the player is a spectator; If a player is a spectator they will have a completely separate raw paper/bukkit inventory snapshot and other data while in spectator (like effects, attributes, etc). For example, if a player is in spectator, and an item is given to them, it will be stored in their inventory but they will not see it- but if they are not a spectator they will see it
void respawn() // Respawns the player instantly at their spawnpoint; respawning a player is defined as changing them from a spectator to a non spectator at their spawnpoint or whatever other location specified
void respawn(GameLocation location) // Respawns the player instantly at a specified custom location instead of just merely the player's spawnpoint
void respawn(int ticks, Supplier<GameLocation> location) // Respawns the player after a time delay at a supplied location
void cancelRespawn() // Cancels any active respawns and their timers on this player; Calling one of the respawn(...) methods on a player that has an active respawn timer also calls this to cancel prior timers before resetting a new one
GameTimer respawnTimer() // Returns the active respawn timer on the player if it exists
void setSpectatablePlayers(Collection<GamePlayer> players) // Sets players this player can teleport to via their compass when they are a spectator
void setSpectatablePlayers(Supplier<Collection<GamePlayer>> players) // Similar to above but supplies the players directly
void setSpectatableTeams(Collection<GameTeam> teams) // Sets teams this player can access in their spectator menu
void setSpectatableTeams(Supplier<Collection<GameTeam>> teams) // Similar to above but supplies the teams directly
// General methods
void setSpawnPoint(GameLocation location) // Sets a player's spawnpoint at a specified game location
PlayerProfile playerProfile() // Returns the player's profile, the same thing that would be returned by getPlayerProfile on the underlying bukkit player
GameLocation spawnPoint() // Returns the player's spawnpoint
GameTeam getTeam() // Returns the player's team (or null if they aren't in one)
void setGameMode(GameMode gameMode) // Sets the player's gamemode
GameMode getGameMode() // Returns the player's gamemode
void setFoodLevel(int hunger) // Sets the player's hunger/foodLevel
int getFoodLevel() // Returns the player's hunger
void setSaturation(float saturation) // Sets the player's saturation
float getSaturation() // Returns the player's saturation
void setArrowsInBody(int arrows) // Sets the arrows in a player's body
int getArrowsInBody() // Returns the arrows in a player's body
void reset() // Resets the player to the default state, including gamemode, inventory, health, attributes, effects, arrows in body, fire ticks, everything
GameInventory inventory() // the playing inventory, including while offline or spectating
```

**GameInventory**
```java
List<GameItem> contents() // copied storage slots 0-35, retaining empty slots
List<GameItem> hotbar() // copied slots 0-8
GameItem get(int slot) // copied stack; null when empty
void set(int slot, GameItem item) // copied stack; null clears the slot
GameItem getHotbar(int slot)
void setHotbar(int slot, GameItem item)
void give(GameItemType item)
void give(GameItem item)
void giveOrDrop(GameItem item) // drop visible inventory overflow at the player's location
void clear()
void clear(GameItem matching) // remove similar stacks; null clears everything
// slots 0-8 hotbar, 9-35 storage, 36-39 feet/legs/chest/head, 40 offhand
```

`InventoryLayouts` in `api.item` persists kit arrangements for all modules. It restores only the current kit, preserving item counts and falling back to the current kit if an old arrangement no longer fits.

## TEAM SYSTEM
**TeamManager**
```java
GameTeam newTeam() // Creates a new team on fully default settings
GameTeam newColoredTeam() // Creates a new team with preset settings based on tracking current teams and colors
Collection<GameTeam> getTeams() // Returns the teams that currently exist
Collection<GameTeam> getSpectatorTeams() // Returns the teams that have all players spectators
Collection<GameTeam> getNonSpectatorTeams() // Returns the teams that have at least one non spectator player on them
```
**GameTeam**
```java
GameTeam addPlayer(GamePlayer player) // Adds a player to the team
GameTeam removePlayer(GamePlayer player) // Removes a player from the team
GameTeam clearPlayers() // Clears all players from the team
void remove() // Removes the team and also from the team manager
Collection<GamePlayer> getPlayers() // Returns the players on the team
Collection<GamePlayer> getSpectators() // Returns players on the team who are spectators
Collection<GamePlayer> getNonSpectators() // Returns players on the team who are not spectators
boolean allSpectators() // Returns whether or not all players on the team are spectators
// Properties
GameTeam setColor(NamedTextColor color) // Sets the team's color
NamedTextColor color() // Returns the team's color
GameTeam setDisplayName(Component displayName) // Sets the team's display name
Component displayName() // Returns the team's display name
GameTeam setItem(GameItemType item) // Sets the team's representative item
GameTeam setItem(GameItem item) // Similar to above but takes in a GameItem
GameItem item() // Returns the team's representative item
GameTeam setTeamGlow(boolean glow) // Sets whether or not there is team glow (as in being able to see your teammates glowing in your team color)
boolean teamGlow() // Whether or not team glow is enabled for the team
GameTeam setPrefix(Component prefix) // Sets the team's prefix
Component prefix() // Returns the team's prefix
GameTeam setSuffix(Component suffix) // Sets the team's suffix
Component suffix() // Returns the team's suffix
GameTeam setFriendlyFire(boolean friendlyFire) // Sets whether or not friendly fire is enabled
GameTeam setFriendlyFireDamageTypes(Collection<DamageType> damageTypes) // Sets a list on what damage types are allowed in friendly fire
GameTeam setFriendlyFireKillCredit(boolean friendlyFireCredit) // Sets whether or not kill credit is awarded for a friendly fire kill
boolean friendlyFire() // Returns whether or not this team's friendly fire is enabled
Collection<DamageType> friendlyFireDamageTypes() // Returns the friendly fire damage types
boolean friendlyFireKillCredit() // Returns whether or not kill credit is awarded on killing a teammate
GameTeam setSeeFriendlyInvisibles(boolean seeFriendlyInvisibles) // Sets whether or not teammates can see other invisible teammates
boolean seeFriendlyInvisibles() // Returns whether or not teammates can see other teammates invisible
GameTeam setNametagVisibility(Team.OptionStatus nametagVisibility) // Sets team nametag visibility rule
Team.OptionStatus nametagVisibility() // Returns team nametag visibility rule
GameTeam setCollisionRule(Team.OptionStatus nametagVisibility) // Sets team collision rule
Team.OptionStatus collisionRule() // Returns team collision rule
```
## BORDER SYSTEM
**BorderManager**
```java
enum BorderShape {CUBOID, CYLINDROID, ELLIPSOID} // The available 3D geometric border shapes
GameBorder newBorder(GameRegion region) // Creates a cuboid border from a region
GameBorder newBorder(BorderShape shape, GameLocation center, Vector dimensions) // Creates a border with specified shape, center, and dimensions
void setDamage(double damage) // Sets border damage
void setDamageInterval(int interval) // Sets interval in ticks
Collection<GameBorder> borders() // Returns active borders
void clear() // Removes all borders
double damage() // Returns border damage amount
double damageInterval() // Returns border damage interval
double particleSpacing() // Returns particle spacing
double particleViewDistance() // Returns particle view distance
Particle defaultParticle() // Returns border particle
Particle movingParticle() // Returns moving border particle
```
**GameBorder**
```java
GameBorder setCenter(GameLocation target) // Moves center instantly
GameBorder setCenter(GameLocation target, int ticks) // Moves center over time
GameBorder setDimensions(Vector target) // Changes dimensions instantly
GameBorder setDimensions(Vector target, int ticks) // Changes dimensions over time
boolean containsLocation(GameLocation location) // Returns whether location is inside border
boolean containsLocation(double x, double y, double z) // Returns whether relative coordinates are inside border
BorderShape shape() // Returns border shape
GameLocation center() // Returns border center
Vector dimensions() // Returns border dimensions
boolean isMoving() // Returns whether border is moving or resizing
```
## GAME STORAGE
**GameStorage**
```java
GameStorage player(GamePlayer player) // Returns this game's persistent storage for an owned player
GameStorage player(UUID uuid) // Returns this game's persistent storage for a player UUID, including offline players
<T> T get(String key, Class<T> type) // Returns a saved value as the specified type, or null if absent
<T> T get(String key, Class<T> type, T fallback) // Returns a saved value, or the fallback if absent
void set(String key, Object value) // Saves a copied value immediately; supports data records, collections, and GameItem; null removes the key
boolean contains(String key) // Returns whether this scope has a saved value under the key
boolean remove(String key) // Removes a saved value and returns whether it existed
void clear() // Removes all values in this scope; game values and each player's values are separate
```
