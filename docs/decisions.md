# Decisions

Non-obvious choices, with the reason and the alternatives. Newest step last.

## Step 1: core

### Damage event: `ServerLivingEntityEvents.AFTER_DAMAGE`
- **What:** hits are taken from Fabric's `AFTER_DAMAGE`.
- **Why:** checked in the fabric-entity-events-v1 jars for 26.1.x and 26.3: it is injected at `TAIL` of
  `LivingEntity.hurtServer`, so it only fires for hits that went through (cancelled hits, invulnerable
  targets and already dead targets return early) and it fires *after* `die()` for a lethal hit. So
  `isDeadOrDying()` (health <= 0) at that point reliably says "this hit killed the player", which is the
  design's "no swap on death". A totem of undying has already restored health to 1 by then, so a
  player saved by a totem counts as alive and is swapped (they survived the hit).
- **Alternatives:** `ALLOW_DAMAGE` (runs before the hit: the damage may still be cancelled or reduced
  to nothing, and death is unknown); `AFTER_DEATH` plus a flag (more state for the same answer).
- `damageTaken <= 0` or `blocked` (shield) means no swap: the player took no damage.

### Swaps at the end of the tick, not inside the damage event
- **What:** `onDamaged` only notes the damaged player; `END_SERVER_TICK` does all swaps of that tick.
- **Why:** damage happens in the middle of entity ticking or packet handling. Teleporting two players
  (possibly across dimensions, which removes them from one level and adds them to another) from there
  is asking for trouble. End of tick is still the same tick as the hit, and both teleports of a swap run
  back to back in one call. It also gives a natural place to enforce "a player is in at most one swap
  per tick", so two players hit by the same explosion swap once instead of swapping and swapping back.
- The player is re-checked at the end of the tick (died from a second hit in the same tick, left).
- **Alternative:** swap right inside `AFTER_DAMAGE`: simpler, but cross-dimension teleports during
  entity iteration and ping-pong swaps within one tick.

### No recursion
- A `swapping` flag makes hits that arrive while swaps run (e.g. a teleport side effect) do nothing.
- Every player is in at most one swap per tick (damaged one or partner).
- Damage *after* the swap (landing in lava next tick) is a new, real hit and may swap again; the
  per-player cooldown (default 20 ticks) limits that. The swap itself causes no damage (see below).

### Cooldown only for the player who caused the swap
- The design says "between two swaps caused by the same player". The partner is not put on cooldown:
  being swapped is not causing a swap. Ignored damage types and failed swaps don't use it up.
- If the server tick counter goes back (another world loaded in single player), the cooldown is not
  enforced instead of blocking for a very long time.

### Teleport: `Entity.teleportTo(ServerLevel, x, y, z, Set<Relative>, yRot, xRot, resetCamera)`
- Same signature in 26.1, 26.1.2, 26.2 and 26.3 (javap). For a `ServerPlayer` it goes through
  `ServerPlayer.teleport(TeleportTransition)`, which handles a dimension change and drops the vehicle.
- No relative flags: absolute position and rotation; the client's velocity becomes zero. Afterwards
  `resetFallDistance()`, `setDeltaMovement(ZERO)` and `hurtMarked = true` (velocity packet).
- `stopRiding()` and `ejectPassengers()` on both before teleporting.
- `keepFacing`: each passes its own captured yaw/pitch, otherwise the other's.
- If the second teleport of a swap fails, the first one is undone (half a swap is worse than none).

### Safe spot when the target is inside blocks
- The target is where the other one stood, so normally free; it is not when the other was crawling
  through a one block gap (or, later, for a mob of another size). `SafeSpotSearch` (pure) gives offsets
  to try: target, 1-2 blocks up, 1 down, then rings up to 2 blocks away. A spot counts as free if the
  standing bounding box collides with nothing (`Level.noCollision(entity, box)`: blocks, world border,
  hard entities).
- If no standing spot is found, a player may still fit crawling: the swimming-pose box is tried and the
  player is put into `Pose.SWIMMING` right away. Without that, the standing head would sit in the block
  above for the tick until vanilla fixes the pose, and `in_wall` damage would hit.
- Last resort (nothing free within the range): the target as is, with a warning in the log.
- Going up at most 2 blocks: a fall of up to 3 blocks never hurts, and fall distance is reset anyway.
- (Changed by the review fixes below: crouching, pose timing, harmful blocks.)

### Config
- Parsed key by key from a `JsonObject` instead of Gson data binding: one wrong value (`"cooldownTicks":
  "abc"`) only resets that key, with a warning, instead of throwing the whole file away. Out-of-range
  numbers are clamped (`cooldownTicks >= 0`, `mobSearchRadius` 1..256), non-whole numbers rejected.
- A file that is not JSON at all: defaults, a large ERROR block in the log, and the file is **not**
  overwritten, so the owner's edits are not lost.
- `configVersion` = 1. A file with a higher version (written by a newer mod) is read for the keys we
  know but never rewritten, so a downgrade doesn't destroy newer settings.
- The normalized file is written back only when its text changes, via temp file + atomic move.
- `"ignoredDamageTypes": null` means "default", `[]` means "nothing ignored" (same as damageblockswap).
- All design keys are in the file from the start (also `mobFallback`, `mobSearchRadius`,
  `chatMessages`, which are used by later steps), so the file layout does not change between steps.
- The settings are an immutable record swapped as a whole; the service reads it once per hit.

### Default ignored damage types (`#damageplayerswap:ignored`) (replaced in step 4: only the void)
`drown, starve, freeze, in_wall, cramming, out_of_world, outside_border, generic_kill, on_fire, dry_out`
(all checked against the vanilla 26.1.2 damage type list). `in_fire`, `lava`, `hot_floor`, `cactus` are
deliberately *not* in it: they come from touching something, and swapping away from it is the fun.
`dry_out` cannot hit players in vanilla but is the same kind of "lasting condition" damage.
(`wither` was added by the review fixes below.)
Unknown ids/tags in the config are warned about once the server has started (registries exist only then).

### Fake players
Fabric `FakePlayer`s (machines) neither cause swaps nor are partners. They are not in the player list
anyway; the check is for mods that hurt them.

### Gametests
- Gametests run in parallel and share one server player list. Each test therefore builds its own
  `SwapService` whose partner list is only that test's mock players, and the mod's own service is paused
  in the gametest class. A test-only `AFTER_DAMAGE` listener routes real hits of a test's players to that
  test's service, so the real event path (`hurtServer` -> `AFTER_DAMAGE` -> swap) is still tested.
- Mock players take no damage until their (fake) client reports the world loaded; tests send
  `ServerboundPlayerLoadedPacket` to the connection.
- `makeMockServerPlayerInLevel` is deprecated for removal but present in 26.1-26.3; suppressed.
- The mock player hard-codes `gameMode()` = CREATIVE, so spectators can't be tested in a gametest; the
  spectator rule is covered by `PartnerPickerTest`.
- The service is created when `DamagePlayerSwap` loads, not in `onInitialize`: the gametest entrypoint
  can run before the mod's own.

### Version differences found
- (Found in the review fixes) `Entity.hurtMarked` (26.1-26.2) was renamed to `Entity.syncVelocity` in
  26.3, so step 1 did not compile on 26.3. `VelocitySync` finds the public boolean field by name with a
  `VarHandle` (`MethodHandles.publicLookup()`), trying `syncVelocity` first; 26.x is unobfuscated, so the
  names hold at runtime. If neither exists it warns once and does nothing: the teleport without relative
  flags already sets the player's client velocity to zero, the flag only makes sure. A gametest checks
  that the field is found. Alternative: drop the flag (would lose the explicit velocity sync for the mob
  fallback of a later step, where no player teleport packet carries it).
- 26.3 moved the `EntityType.MINECART`, `PIG`, ... constants to a new class `EntityTypes`. The gametests
  look entity types up by id in `BuiltInRegistries.ENTITY_TYPE` instead, which works in all versions; no
  MethodHandle bridge was needed.

## Step 1: review fixes (`.opus/runs/review_1.md`)

### Fall damage after being swapped into the air (MAJOR, fixed) (removed in step 4: no fall protection)
- **What:** after a swap both players are "fall protected" (`FallProtection`, pure, unit-tested). Their
  next fall damage (`DamageTypeTags.IS_FALL`: fall, stalagmite, ...) is cancelled through Fabric's
  `ALLOW_DAMAGE`, and that uses the protection up. At the end of every later tick it is dropped once the
  player is settled (on the ground, in water or lava, climbing, riding, creative-flying), gone or dead,
  and after 600 ticks at the latest.
- **Why:** the design says "use the same position the other one stood on" *and* "no damage from the swap
  itself (check fall damage on landing)". A partner in the air (creative flight, elytra, jump, sitting on
  a horse: the spot is taken before dismounting) leaves a target in the air. Protecting the fall keeps
  the position exactly as the design wants; the landing simply does not hurt.
- Not cleared in the tick of the swap, and right after the teleport the server's `onGround` is set from
  the blocks under the new spot: until the client confirms the teleport its movement packets are ignored
  (`ServerGamePacketListenerImpl.awaitingPositionFromClient`), so `onGround` would still say "on the
  ground" from the old spot and end the protection mid-air.
- A cancelled fall hit does not reach `AFTER_DAMAGE`, so it causes no swap either.
- **Alternatives:** move the target down to the ground (changes the position the design asks for, a
  deep search through caves and over the void, and lands a player next to a flying admin on the floor
  far below); keep resetting `fallDistance` every tick (the last tick of a fall still adds up to ~4
  blocks, which can hurt).
- Gametests: mock players have no client physics, so a real fall can't be simulated. The tests check
  that a player swapped into the air is not on ground, protected, takes no fall damage and is not
  swapped by it, and that the protection ends on landing and a later fall hurts again.

### Pose only after both teleports (minor 2, fixed)
`safeSpot` now only returns the pose; it is set after the second teleport went through, so a rolled back
swap leaves no crawling pose behind. The dismount is not undone in a rollback: getting back on a vehicle
can fail and a failed teleport is very rare; it causes no harm.

### Crouching and harmful fallback spots (minor 3, fixed)
- The exact target is tried standing, crouching (1.5 high), then crawling, before any other spot: the
  partner stood, crouched or crawled exactly there, so one of them fits. Only then the rings.
- The fallback spots (never the exact target, where the partner just was) are skipped if the box or the
  block layer under it holds lava, fire, a campfire, magma, cactus, sweet berry bush, wither rose or
  powder snow. A fallback spot without a floor is fine now: fall protection covers it.

### Several players hit in one tick (minor 4, documented, no change)
- A, B and C hit by one explosion: A swaps with B, and C finds every partner already swapped this tick
  and is not swapped. That is the rule "a player takes part in at most one swap per tick", which is what
  prevents ping-pong; the next hit of C swaps normally.
- "Partner removed/dead after the pick": the candidates are taken at the start of the same
  `processPending` call, and nothing in between can kill or remove a player (swaps cause no damage, and
  hits during a swap are ignored). Picking again would be dead code.

### Pause ends when the server stops (minor 5, fixed)
`SwapService.stopped()` (on `SERVER_STOPPED`) also clears `paused`. Not on `SERVER_STARTED`: the gametest
class pauses the mod's own service before the server starts.

### Config rewrite keeps what the owner wrote (minor 6, fixed)
Unknown keys (typos like `"enabeld"`) and own `_` keys are kept at the end of the rewritten file, and a
value of the wrong type stays as written (the default is used and the warning repeats on every load until
it is fixed). Only the mod's own `_help` keys are regenerated. `//` comments, which the lenient Gson
parser accepts, are still lost: Gson's tree has no comments. Keeping them would need our own JSON writer;
the `_` keys are the documented way to comment.

### Config help text (minor 7, fixed)
"Read when the game (single player) or the server starts."; `/dps reload` comes with the commands step.

### `wither` in the default ignored tag (minor 8, fixed)
The wither effect is periodic damage like `on_fire`, the design's "other repeating" damage. Not added:
`sweet_berry_bush` and `campfire`. Like `cactus` and `hot_floor` they come from touching a block, and
being swapped away from it is the point (see "Default ignored damage types").

### Hits from packets and "same tick" (minor 9, documented)
Melee hits arrive in packets, which the server handles between ticks; they are swapped at the end of the
next tick (≤ 50 ms) and their cooldown counts from that tick. The javadoc says so now. No change in
behaviour: swapping inside packet handling is what "Swaps at the end of the tick" avoids.

### Tests (minor 10)
- Added: a hit during a swap is ignored (a real `hurtServer` from inside the swap through the test's
  `AFTER_DAMAGE` route; `SwapService.setSwapObserver` is the seam, called after each swap while hits are
  still ignored), crouching and crawling at the target, the fall protection, pause ending on stop, the
  config keeping keys, and `FallProtectionTest`.
- Not added: a rollback test (no way to make a vanilla `teleportTo` of a player fail in a gametest), a
  totem test, a `FakePlayer` test and `blocked`/`damageTaken <= 0` tests. These are one-line checks on
  values Fabric passes in; a gametest would only test the test's own call.
- Mock players of a test that fails before `finish()` stay in the player list. Accepted: the build has
  already failed then, and the gametest server stops right after.
- The review saw "14 required tests" for 13 methods. The fresh run reports 20 for 19 `@GameTest`
  methods, so the difference is a constant one test that is not from `SwapGameTest` (the log does not
  name the tests, so its source was not identified). All pass; none of ours is missing.

## Step 2: mobs and commands

### Mob fallback: when it applies
- **What:** a damaged player swaps with a mob only when `PartnerPicker` finds no eligible player. That
  includes "every other player was already swapped this tick" (three players in one explosion: two swap,
  the third takes a mob) and "the other players are in other dimensions" with `sameDimensionOnly`.
- **Why:** the design's rule is "if no other player is eligible", and eligibility already includes both
  cases. A player is never skipped in favour of a mob while a player partner exists.

### Which entities are mobs (`MobPicker`, pure, unit-tested)
- **What:** loaded `LivingEntity`s that are not a `Player` (so neither real nor Fabric fake players), in
  the damaged player's own level, at most `mobSearchRadius` blocks away (a sphere: the entity lookup uses a
  box, `MobPicker` cuts it to the distance), alive (`isAlive() && !isDeadOrDying()`), not of a type in
  `#damageplayerswap:never_swap`, not swapped already this tick, and not riding together with the player
  (same root vehicle: its own horse, a parrot-like passenger). Uniform choice, like the partner choice.
- **Why "not riding together":** the swap dismounts both first, so swapping with one's own horse is a
  plain dismount with the positions barely changed. Not in the design text; it is the "no pointless swap"
  reading of it. Alternative: allow it (looks like a bug to the player).
- Not excluded on purpose: tamed, leashed, named or persistent mobs, villagers, and fish (a fish swapped
  onto land dries out; that is a mob, the player takes no damage). The design names only the tag as the
  exclusion mechanism, and the tag can be extended by a datapack.
- Only loaded entities are seen (`Level.getEntities`); nothing is loaded for the search.

### `#damageplayerswap:never_swap`
`minecraft:ender_dragon`, `minecraft:wither` (the two vanilla bosses), `minecraft:armor_stand` and
`minecraft:mannequin` (living entities that are not creatures: "exclude the non-living"). All four ids
exist in 26.1, 26.1.2, 26.2 (`EntityTypeIds`) and 26.3 (checked with javap). Non-living entities (boats,
minecarts, items, the dragon's parts) are not `LivingEntity`s and never seen at all. Not in the tag:
`elder_guardian` and `warden` (strong mobs, but not bosses with a boss bar; swapping with them is the fun).
The tag is checked with `BuiltInRegistries.ENTITY_TYPE.wrapAsHolder(type).is(tag)` (same in 26.1-26.3;
`EntityType` has no `is(TagKey)`; `builtInRegistryHolder()` would work too but compiles with a
deprecation warning).

### Mob swap details
- Same swap code as for two players (`EntitySwapper`): the mob goes to the player's spot, the player to
  the mob's, both in the same call. A mob of another size gets the existing safe-spot handling (its own
  pose only; poses are only adapted for players).
- The mob is fall protected like a player (cancelled next fall damage until it is settled). The swap may
  put it where the player was flying. `SwapService` keeps the protected mob objects; a mob that went
  through a portal is a new object, the old one counts as gone.
- The damaged player's cooldown is used up as for a player swap.
- Chat (`chatMessages`): only the damaged player is told (`swap.mob`), with the mob's display name.

### Gametests and the mob search
Gametests run side by side in one level, so a test's mob search would see other tests' mobs. Each test's
service gets a mob filter (`SwapService.setMobFilter`, test-only seam) that admits only that test's own
mobs; the real `Level.getEntities` lookup, radius and tag check still run. Test mobs have no AI and no
gravity so they stay where they were put.

### Commands: `/damageplayerswap`, alias `/dps`
- **What:** `status`, `pause`, `resume`, `reload`; the whole command requires permission level 2
  (`Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)`, same in 26.1-26.3), so non-operators don't even
  see it. The alias is a brigadier redirect, as in damageblockswap.
- **Why the long name too:** the same pattern as the sister mod (`/damageblockswap` + `/dbs`); the short
  name is the one documented. Alternative: only `/dps` (a clash with another mod's `/dps` would leave no
  way to reach ours).
- `pause` is in memory only and ends when the server stops (step 1 review fix). Pause/resume/reload
  replies are broadcast to operators and the log like vanilla admin commands; `status` is not.
- `reload` keeps the current settings when the file is not valid JSON (at startup the same file means
  defaults): switching a running game to defaults because of a typo would be a surprise. Per-key problems
  (wrong type, unknown damage type ids) are applied as at startup and counted in the reply; the details
  are in the log.
- Return values for `/execute store`: `status` 1 when swaps can happen now, `pause`/`resume` 0 when
  nothing changed, `reload` 0 when the file was rejected.
- `DpsCommand.Target` bundles the service, the config and the reload function, so a gametest can run the
  real command tree against its own service (running `/dps resume` on the real dispatcher would unpause
  the mod's own service, which the other gametests need paused).

### Messages
All texts go through `Component.translatableWithFallback` (`Messages`), with `en_us.json` and
`ru_ru.json`. The mod is server-side, so a vanilla client shows the English fallback. `MessagesTest`
checks that the fallbacks equal `en_us.json`, that no key is unused and that `ru_ru.json` has the same
keys and argument counts. The Russian partner message is in the present tense ("%s получает урон, и вы
меняетесь местами") so it needs no grammatical gender.

### Logging (`logging`)
Every swap is logged with names, dimensions and positions; mob swaps with the mob's name and type id.
Config warnings, reload results and failed swaps are logged regardless of the setting (they are not
swaps, and an admin needs them).

### Version check
Compiled (main, test, gametest) against 26.2 and 26.3, and the gametests were run on 26.3 with the
`fabric.mod.json` version range loosened for that run only (the range itself is step 3).

## Step 2 review fixes (`.opus/runs/review_2.md`)

### Mob swaps must be safe for the player (MAJOR 1, minor 2, minor 3) (step 4: only with `safeMobSpotCheck`, off by default)
- **What:** a mob swap is planned before anything moves (`EntitySwapper.planWithMob`). The plan is refused if:
  - the player would be inside blocks at the mob's spot in every pose and no nearby fallback spot fits
    (no "use the target as is" for mobs);
  - the box, or the block layer right under it, holds lava, fire, a campfire, magma, cactus, a berry bush,
    a wither rose or powder snow;
  - the player's eyes would be in water;
  - going down the columns under the box, the first layer that stops a fall (any block with a collision
    shape, or any fluid) is harmful, or no such layer exists down to the bottom of the world (the void);
  - the mob fits nowhere at or near the player's spot.

  `SwapService` tries up to `MAX_MOB_TRIES` (16) eligible mobs in a uniformly random order
  (`MobPicker.inRandomOrder`, unit-tested) and swaps with the first one whose plan works. If none works,
  nothing happens (a log line with `logging`). Covered by the gametests `mobsWithAnUnsafeSpotAreSkipped` and
  `noMobSwapWhenTheMobWouldBeStuckInBlocks`.
- **Why:** the design says "No damage must come from the swap itself". Striders on the lava sea, ghasts
  above it, and fish or squid in deep water are common candidates. Drowning and suffocation are ignored
  damage types, so they would not even swap the player out again.
- **The mob is not checked for hazards at the player's spot:** the player was just hurt there, and
  passing the danger on to the mob is the point of the mod. The mob is only kept out of solid blocks.
- **Why at most 16 tries:** each plan may scan block columns down to the bottom of the world. With
  `mobSearchRadius` 64 there can be hundreds of mobs. Sixteen random tries find a safe mob almost
  always when one in a few is safe, and keep the cost bounded. Alternative: check all of them (unbounded
  cost on a hit).
- **Not refused:** a fall onto solid ground (fall protection cancels that damage), and a shallow puddle
  below the eyes.
- **Player swaps keep the lenient path:** the partner was standing there, and both have the same size.
- **Shulker (minor 3):** the free-spot test now leaves out the partner's own collision box. A shulker or
  boat-like partner leaves the spot in the same swap, so the player gets exactly the mob's position. The
  check is vanilla's `noCollision(Entity, AABB)` split into its parts (`noBlockCollision`,
  `noBorderCollision`, and the entity part with the partner filtered out). All of these exist with the
  same signatures in 26.1.2, 26.2 and 26.3 (javap).

### Smaller fixes
- **minor 4:** `protectedMobs` is cleared when no fall protection is left. A protection used up in
  `allowDamage` no longer keeps the mob object until the next swap.
- **minor 5:** the README now says that leashed mobs can be picked and that the leash then breaks. The
  behavior itself stays: the design names only the tag as the exclusion mechanism.
- **minor 6, bare `/dps`:** `/dps` and `/damageplayerswap` with no subcommand show the status.
- **minor 7:** the `/dps status` count really is "players in play in all dimensions, the asker included".
  The asker can be swapped too, so counting them is right. The text now says exactly that, and with
  `sameDimensionOnly` the extra line says that the count is for all dimensions. Not done: a per-dimension
  count (more text for little use).
- **minor 8:** new gametests for the real `DamagePlayerSwap.reloadConfig` with a broken file (the
  settings and the file stay as they were; the original file is restored afterwards), for permission
  level 2 passing and level 1 failing (`LevelBasedPermissionSet.GAMEMASTER`/`MODERATOR`, same in
  26.1-26.3), for a bare `/dps`, and for the shulker spot.
- **minor 9:** the stale "/dps pause (a later step)" comment and the no-op `protectedMobs.remove(player)`
  in `forget` are gone.

### Review points not changed
- **minor 6, the English reason in the Russian reload reply:** the reason is the JSON parser's own text
  (Gson's message, with a line and column). It can't be translated, and dropping it would leave an
  in-game operator without the one detail they need to fix the file. The sentence around it is
  translated. Alternative: only "see the server log" (worse for an operator without log access).
- **minor 8, tests for `chatMessages=false` and `logging=false`:** a mock player has no client that would
  record received system messages, and log output is not captured in the gametests. Both settings are
  a single `if` around the send/log call in `SwapService.processPending`. Not tested; checked by reading.
- **minor 8, real `/dps pause|resume` on the game dispatcher:** not done, for the reason the review
  itself gives (it would unpause the mod's shared service that the other gametests need paused). The
  same command tree runs against the test's own service.

## Step 3: tests and build

### Gametests: what was already there, what was added
The design's gametest list (swap of two mock players, dead player not swapped, cooldown, ignored damage
type, mob fallback with one player, `never_swap`, no recursion) was already covered by steps 1 and 2
(`swapsTwoPlayersKeepingFacing`, `lethalHitDoesNotSwap`, `deadPlayersAreNeitherSwappedNorPartners`,
`cooldownBlocksTheNextSwap`, `ignoredDamageTypeDoesNotSwap`, `aloneSwapsWithANearbyMob`,
`neverSwapEntitiesAreNotPicked`, `hitDuringASwapIsIgnored`). The only gap was no recursion for a mob
swap: `hitDuringAMobSwapIsIgnored` hits the player for real (through `AFTER_DAMAGE`) while its mob swap
runs and checks that no second swap follows. Nothing was rewritten: the existing tests already use the
real event path where it matters.

### Version range: `["~26.1", "~26.2", "~26.3"]` (replaced, see "One jar per Minecraft version" below)
An array in `depends` means "any of these". `~26.1` is `>=26.1 <26.2`, so it takes 26.1, 26.1.1 and
26.1.2. The range is exactly what the CI matrix tests; a later version (26.4) has to be added to the
matrix first. Alternative: `>=26.1` (would claim versions nobody tested).

### Matrix run locally
`./gradlew clean build -Pminecraft_version=X -Pfabric_api_version=Y` for all five pairs of
`build.yml`: 26.1, 26.1.1, 26.1.2 (Fabric API 0.155.3+26.1.2), 26.2 (0.161.0+26.2), 26.3
(0.167.0+26.3). Each compiled, passed the unit tests and passed all 36 required gametests; the logs show
that the test server really loaded that Minecraft and Fabric API version. Nothing had to change in the
code: the two version differences (`hurtMarked`/`syncVelocity`, `EntityTypes`) were bridged in step 1.
Fabric API 0.155.3+26.1.2 loads on 26.1 and 26.1.1 too, so the three 26.1.x builds share it (as the
design says).

### `fabric-api` dependency kept at `>=0.154.0+26.1.2` (replaced, see below)
Every Fabric API of 26.2 and 26.3 is newer, so the one lower bound fits all versions; the Minecraft
range already keeps a wrong Minecraft out.

### Workflows
`build.yml` already had the five-version matrix from the scaffold; checked against the design and
kept. `release.yml` still titled releases "Damage Block Swap" (copied from the sister mod): fixed.
Open point: the release builds one jar, against the default version (26.1.2). The matrix proves that
the *source* builds and passes on every version; it does not run the 26.1.2-built jar on 26.2/26.3.
The known differences are bridged by name at runtime, so the one jar should work, but that was not
tested. Alternative for a later release: one jar per version from the matrix (what the comment in
`build.yml` suggests).

## Step 3 review fixes

### One jar per Minecraft version (MAJOR 1, minor 3, minor 4)
The released jar was built against 26.1.2 but claimed 26.1-26.3, and only the *source* was tested on
26.2/26.3; a changed return type or descriptor would compile everywhere and still fail the old jar with
`NoSuchMethodError`. Now every matrix entry builds its own jar (`damageplayerswap-<mod>+<minecraft>.jar`,
`version = mod_version + "+" + minecraft_version` in `build.gradle`), and `processResources` writes the
exact versions into `fabric.mod.json`: `"minecraft": "<minecraft_version>"` (exact match, no `~`) and
`"fabric-api": ">=<fabric_api_version>"`. So each jar is the bytecode that was tested, on the only
Minecraft version it accepts, with a Fabric API floor that is the tested one. This also settles minor 3
(`~26.1` took the untested 26.1.3) and minor 4 (`>=0.154.0` was never tested; now the floor is
0.155.3+26.1.2 / 0.161.0+26.2 / 0.167.0+26.3, and the loader's own error names the version needed).
Alternatives: run the gametests of the matrix against the 26.1.2 jar (would need a second Loom
run configuration with a foreign jar on the classpath, fragile); keep one jar and say "untested" (the
review's point). Cost: users pick the jar for their version; a new patch version needs a matrix entry.

### Release only after the whole matrix passed (MAJOR 2)
`build.yml` is now also a reusable workflow (`workflow_call`, input `mod_version`) and uploads the jar of
every version (`jar-<minecraft>`). `release.yml` calls it and its `release` job `needs` it, downloads all
jars and creates the release with them: a tag whose matrix is red on any version publishes nothing. Tag
pushes no longer trigger `build.yml` directly (`push.branches: ['**']`), so a tag is built once. The
misleading comment in `build.yml` was rewritten.

### Gametests (minor 5, minor 6)
- `hitDuringAMobSwapIsIgnored` now also checks that the hit during the swap really took health. The
  cooldown check of the player-swap twin is not copied: here the hit player is the one who caused the
  swap, so it is on cooldown anyway and the check would prove nothing; "no second swap" is checked by
  the empty `processPending`.
- New `leavingPlayerIsForgotten`: after `forget` (what `DISCONNECT` calls) the player's cooldown and a
  not yet handled hit are gone. The `DISCONNECT` wiring itself needs a real connection and is not
  tested. A player who left is not a partner because partners come from the server's player list; in
  the gametests that list is the test's own, so there is nothing to test there.
- Not done: a gametest for spectators (mock players are always CREATIVE, see step 1; covered by
  `PartnerPickerTest`) and a teleport that by itself hurts someone (no vanilla teleport does; the
  `swapObserver` seam test covers the guard), as the review itself accepts.

### README (minor 7)
The version table was dropped in favour of a pointer to the matrix in `build.yml`, so they can't drift
apart; "each one is built and tested in CI" now describes what the workflows do (one jar per version,
release only when all pass). Whether the first GitHub run is green cannot be checked from here (no
pushes); the local run of the same matrix is recorded below.

### Matrix run locally after the fix
`./gradlew clean build --no-daemon -Pminecraft_version=X -Pfabric_api_version=Y` for all five pairs of
`build.yml`. Each produced `damageplayerswap-0.1.0+X.jar` whose `fabric.mod.json` says
`"minecraft": "X"` and `"fabric-api": ">=Y"`, and passed the unit tests and all 37 required gametests on
a test server that loaded Minecraft X with Fabric API Y. The loader resolves `depends` in the test run
too, so the exact-version predicate is proven to accept its own version (26.1 included). Not proven:
that a jar is refused on another version (loader behaviour, not tested here), and the GitHub workflows
themselves (`workflow_call`, artifacts, release job) — they can only run on GitHub, after a push.

## Step 4: owner's changes (less protection, more swaps)

### No fall protection, fall distance kept
- **What:** `FallProtection` (and its unit test), the `ALLOW_DAMAGE` hook and `resetFallDistance()` after
  the teleport are gone. Velocity is still reset (the design only dropped the fall part).
- **Why:** the owner wants fall damage after a swap to happen as usual. Checked in the 26.1.2 jar
  (`javap -c`): neither `Entity.teleportTo` nor `ServerPlayer.teleport` resets `fallDistance` (only
  landing, water, climbing, bubble columns, riding and cobwebs do), so not resetting it is the vanilla
  `/tp` behaviour. A player falling 20 blocks who is hit by an arrow and swapped onto the ground takes the
  fall damage on the next movement; a player swapped into a partner's spot in the air falls from there.
- `EntitySwapper.settle` still sets `onGround` to match the new spot: it was added for the protection,
  but a stale "on ground" in mid air would be wrong for vanilla too; harmless to keep.
- **Gametest:** `fallDamageAfterASwapIsNotPrevented` swaps a player with `fallDistance = 10` into the air,
  checks the distance is kept, and lands it through vanilla `causeFallDamage`: it hurts and (fall is not
  ignored) swaps again.

### `safeMobSpotCheck`, default false
- **What:** new key `safeMobSpotCheck` (default `false`, layout `configVersion` stays 1: a file without
  the key gets it added on the next load, like any missing key). Off: the mob fallback takes one random
  eligible mob (`MobPicker.inRandomOrder` with limit 1) and swaps exactly like two players
  (`EntitySwapper.swap(a, b, keepFacing)`). On: the step 2 behaviour (`planWithMob`, up to 16 random mobs,
  refuse unsafe spots). (Changed by the step 4 review fixes below: off also refuses a mob when either
  would be stuck in blocks, and then tries the next one.)
- **Kept even when off:** the "inside blocks" handling (target pose, then the nearest free spot from
  `SafeSpotSearch`). That is not a check of the mob's spot but the design's "no suffocation from the swap
  itself", the same as for two players; and now that `in_wall` is no longer ignored, a player put inside
  a block would be swapped again on every suffocation hit. So `SafeSpotSearch` and `SafeSpotSearchTest`
  stay unchanged: they are used by every swap, not only by the mob check.
- **Alternative:** drop the check code entirely. Rejected: the owner asked to keep it behind an option.
- **Gametests:** `mobSpotIsNotCheckedByDefault` (a cow on lava is a partner by default); the two old
  check tests run with the option on (`...WithTheCheck`).

### `#damageplayerswap:ignored` = only `minecraft:out_of_world`
- **What:** drowning, starving, freezing, `in_wall`, cramming, the world border, fire tick, wither, drying
  out now swap. `generic_kill` is out: `/kill` kills, and lethal hits never swap (`isDeadOrDying()` in
  `onDamaged`).
- **Why the void stays:** a player falling out of the world swapped with a partner would drop the partner
  into the void (and the player taking the partner's spot would make dying in the void avoidable).
- **Consequence:** repeating damage (fire, drowning) now swaps once per `cooldownTicks` for as long as it
  lasts; that is what the owner asked for, the cooldown (default 20 ticks) keeps it from being every hit.
- **Alternative:** the void left out too, relying on the death rule. Rejected: the void hurts several
  times before it kills, and the owner named it explicitly.

### Death rule, checked again
- The rule was already in `SwapService.onDamaged`: `AFTER_DAMAGE` runs after `die()` for a lethal hit, so
  `isDeadOrDying()` is true, whatever the damage type. A totem sets health back to 1 before that point.
- **New gametests** (all through the real `hurtServer`, so through `AFTER_DAMAGE`): `deathByAMeleeHitDoesNotSwap`
  (`mobAttack` of a zombie, a non-lethal hit of the same source swaps first), `deathByFallingDoesNotSwap`
  (vanilla `causeFallDamage(40, 1)`), `deathByCactusAtLowHealthDoesNotSwap` (1 cactus damage swaps at full
  health and kills at 1 health), `totemOfUndyingSurvivesAndSwaps` (totem in hand, lethal hit: alive, totem
  used up, swapped).
- **Not tested with real blocks:** a real cactus touch or a real landing need client-side movement,
  which mock players don't have; the tests use the same damage sources and vanilla damage methods.

### Matrix run locally
`./gradlew build` with `-Pminecraft_version`/`-Pfabric_api_version` for 26.1, 26.1.1, 26.1.2, 26.2 and
26.3: all five builds pass, unit tests and all 40 gametests on each. All APIs used by the new tests (`DamageSources.fellOutOfWorld/cactus/onFire/
mobAttack`, `LivingEntity.causeFallDamage(double, float, DamageSource)`, `Items.TOTEM_OF_UNDYING`) were
checked with `javap` in the 26.1.2, 26.2 and 26.3 jars and are the same.

## Step 4 review fixes

The review was saved as `.opus/runs/3f5e445fa505d1056545bc752df6fc71114ea31d.md`, not as `rev_4.md`
(`.opus/step4.sh` calls `review rev_4 "$B"` with the arguments swapped, so the base commit became the
file name; the reviewer reviewed `3f5e445..83fe1b8`, which is step 4). Its findings are handled as
follows.

### No mob is swapped into blocks, also with `safeMobSpotCheck` off (MAJOR 1, MAJOR 2)
- **Problem:** with the check off, a mob swap went through `EntitySwapper.swap(a, b)`, whose last resort
  is "the target as is". Players have the same size, so for them that practically never happens; a mob
  can be much bigger: an iron golem swapped into a player's 1x2 hole was put into the stone and
  suffocated. That breaks the design's "no suffocation from the swap itself"; the step 4 entry above
  ("Kept even when off") claimed the inside-blocks handling was kept, but only the search was, not the
  refusal.
- **What:** every mob swap is planned now (`EntitySwapper.planWithMob(player, mob, checkSpot)`):
  `safeSpot(..., strict = true)` for both, so null if either fits nowhere near its target. Only with
  `checkSpot` (`safeMobSpotCheck`) are the hazards (lava, fire, the void, water over the head) checked
  as well. `SwapService` tries up to `MAX_MOB_TRIES` (16) eligible mobs in random order in both modes and
  takes the first that fits; if none does, nothing happens (logged with `logging`).
- **Why this is not "the spot check" the owner turned off:** being put inside blocks is damage caused by
  the swap itself, not a danger of the mob's spot (lava, void and water stay the player's problem). The
  owner asked to stop refusing mobs because their spot is dangerous for the player.
- **Alternative:** take one random mob and do nothing if it does not fit. Rejected: with one big mob
  next to many small ones, the swap would fail at random although a fitting mob is there.
- **Gametests:** `noMobSwapWhenTheMobWouldBeStuckInBlocks` (default settings) and
  `...WithTheCheck` share one scenario: the golem is never swapped into the stone; once a cow that fits
  is added, the cow is taken and the golem stays. 41 gametests now.

### Death gametests check the rule in `onDamaged` (minor 1)
- `assertLethalDoesNotSwap` brings the dead player back to full health before `processPending`. That one
  also skips dead players, so without this the tests passed even with the death check removed from
  `onDamaged`; now a lethal hit that was noted would be swapped and the test fails.
- **Alternative:** a test-only getter for `pending`. Rejected: one more test hook in production code,
  when the behaviour can be seen from outside.

### Fall damage "from the swap" (minor 3), design exclusions (minor 4), wrapping (minors 5, 6)
- The `EntitySwapper` javadoc, `docs/design.md` and the README now say that fall damage is the one
  exception to "no damage from the swap itself": a falling player swapped onto the ground takes the fall
  gathered so far (the owner asked for no fall protection, so this is intended).
- `docs/design.md` names the other exclusions of the mob fallback (dead mobs, the player's own mount).
- README lines and the `planWithMob` javadoc were rewrapped.

### Not changed: a test that no `ALLOW_DAMAGE` handler exists (minor 2)
- The reviewer suggested checking that the mod registers no `ALLOW_DAMAGE` handler, so a re-added fall
  protection would be caught. Not done:
  - Fabric's `Event` has no public way to list its listeners, so this could only be a text search in
    `DamagePlayerSwap.java`. That proves little (a protection could just as well live in a mixin or in
    `AFTER_DAMAGE`) and breaks on harmless refactors.
  - What the design requires is the behaviour, and that is tested: `swapsTwoPlayersKeepingFacing` and
    `fallDamageAfterASwapIsNotPrevented` check that the swap keeps the fall distance and that the landing
    hurts through vanilla `causeFallDamage`. A protection that resets the fall distance in the swap (as
    `FallProtection` did) fails them.
  - A protection that cancels damage in an event could only be caught by a test that goes through the
    mod's real registration, but the gametests use their own `SwapService` on purpose (tests run side by
    side in one level). That gap stays, rather than a brittle source scan.

## Step 5: release prep (0.1.0)

### No swap below the world (`WorldBottom`)
- **What:** a damaged player whose feet are below the lowest block height of their level
  (`player.getY() < level.getMinY()`, `LevelHeightAccessor.getMinY()`, the same on 26.1-26.3) is not
  swapped, neither with a player nor with a mob, whatever the damage type. The rule is the pure
  `WorldBottom.isBelow(y, minY)` (unit tested); `SwapService` checks it in `onDamaged` (before the
  cooldown, so such a hit does not use it up) and again in `processPending` (a melee hit is noted a
  tick before its swap; the player may have fallen out of the world since).
- **Why:** the ignored tag (only `minecraft:out_of_world`) covered only the void damage itself. An arrow,
  fire or a mob hitting a player who is falling below the world (or the void damage removed from the tag)
  would still have swapped, and the partner would have been put into the void. The README promised that
  a player falling out of the world is never swapped; now that holds for every damage type.
- **Boundary:** feet exactly at `minY` are in the world (standing in the bottom block layer).
- **Not done:** a *partner* below the world is not excluded. Such a partner is already in the void, and
  the request was about the damaged player; excluding partners would be a new rule beyond the design.
  A player above the void (a bridge, a flying player) is a normal partner, as before; with
  `safeMobSpotCheck` a mob above the void is skipped, as before.
- **Alternative:** a margin (e.g. `minY - 1`) or vanilla's void kill height (`minY - 64`). Rejected:
  below `minY` there are no blocks, so any player there can only fall further into the void.
- **Gametests:** `playerBelowTheWorldIsNotSwapped` (hit below the world: no player swap, no cooldown, no
  mob swap with a cow floating next to the player) and `playerFallenBelowTheWorldBeforeTheSwapIsNotSwapped`
  (noted in the world, moved below before the end of the tick).

### Artifact actions: both on v7
- `build.yml` used `actions/upload-artifact@v7`, `release.yml` `actions/download-artifact@v5`. Both are
  now on v7. Checked with `git ls-remote --tags` on the public action repositories (2026-11-29): the
  newest major of upload-artifact is v7, of download-artifact v8. The same major for both was asked
  for, so v7 (the newest that exists for both). v7 of both use the same artifact backend, so the jars
  uploaded by the build jobs are found by the release job.

### Repository name
- The GitHub repository is `de-don/damage-player-swap` (with dashes). Only the links changed (the
  `contact` URLs of `fabric.mod.json`); the mod id `damageplayerswap`, the package
  `io.github.dedon.damageplayerswap` and the jar name stay. `release.yml` uses `${GITHUB_REPOSITORY}` and
  needs no change.

### ru_ru: neutral cooldown text
- "Перезарядка: %s тиков" was wrong for 1, 2-4, 21, ... ticks (Russian plural forms) and Minecraft's
  translations have no plural support. Now "Перезарядка на игрока (тики): %s", correct for every number.

### CHANGELOG 0.1.0
- The changelog was a step-by-step log that also listed things later undone (fall distance reset, fall
  protection, `minecraft:wither` in the ignored tag, the mob spot check on by default). For the first
  release it was rewritten as `## 0.1.0`, describing only the final behaviour.

### Matrix run locally
- `./gradlew clean build -Pminecraft_version=X -Pfabric_api_version=Y` on 26.1, 26.1.1, 26.1.2
  (0.155.3+26.1.2), 26.2 (0.161.0+26.2) and 26.3 (0.167.0+26.3): all five built, unit tests passed and
  all 43 gametests passed. With `WorldBottom.isBelow` forced to `false`, both new gametests fail.

## Step 6: optional client part and `chatBroadcast` (0.2.0)

### Client source set, the same way as damageblockswap
- **What:** `loom.splitEnvironmentSourceSets()`; `src/client/java/.../client` holds `DamagePlayerSwapClient`
  (client entrypoint, key binding), `ModMenuIntegration` (`modmenu` entrypoint), `ClothConfigScreen`,
  `ScreenOpener`. Mod Menu 18.0.0 and Cloth Config 26.1.154 are `clientCompileOnly` (main cannot compile
  against them) plus `localRuntime` (dev runs only, never in the jar or the POM), Cloth without its own
  Fabric API. Same versions, coordinates and repositories as damageblockswap.
- **No `NoClassDefFoundError` without them:** `ModMenuIntegration` imports no Cloth class and returns
  `ClothConfigScreen::create` only after `FabricLoader.isModLoaded("cloth-config")`; otherwise Mod Menu's
  default factory (no "Config" button; damageblockswap checked this in Mod Menu's bytecode). Without Mod
  Menu nothing loads `ModMenuIntegration`. The key binding does the same check and, without Cloth, writes
  a chat line instead. A dedicated server never runs the `client` entrypoint, and Mod Menu (environment
  `client`) never loads there.
- **Server-side by default:** `environment` stays `"*"`; the main entrypoint is unchanged. Vanilla clients
  join as before; a client without the mod simply has no screen.
- **`suggests`, not `recommends` (damageblockswap uses `recommends`):** this mod is installed on servers
  first, and Mod Menu is client-only, so on every server `recommends` would add a loader warning about a
  mod that cannot even be installed there. `suggests` is silent.
- **Key binding (unbound, Options > Controls > Miscellaneous):** the only way to open the screen without
  Mod Menu, like damageblockswap's swap map key. This is why `ScreenOpener` (from damageblockswap) is needed:
  `Minecraft.setScreen` exists up to 26.1.2 and moved to `Minecraft.gui.setScreen` in 26.2 (checked with
  javap on 26.1, 26.1.2, 26.2, 26.3), so the method is found by name with a `MethodHandle`.
  `Minecraft.setScreenAndShow`, which exists in all of them, was not used: it also forces a frame render
  (meant for loading screens).
- **Checked with javap on 26.1, 26.1.2, 26.2, 26.3:** `KeyMapping(String, int, KeyMapping.Category)`,
  `KeyMapping.Category.MISC`, `consumeClick`, `Minecraft.getInstance/getSingleplayerServer/getConnection`,
  `LocalPlayer.sendSystemMessage(Component)`; `KeyMappingHelper.registerKeyMapping(KeyMapping)` in every
  cached fabric-key-mapping-api-v1 (2.0.4, 2.0.5, 2.1.0); Cloth's `ConfigBuilder`, `ConfigEntryBuilder`
  (`startBooleanToggle`, `startIntField`, `startStrList`, `startTextDescription`), `setMin/setMax`,
  `setTooltip(Component...)`, `setSaveConsumer`; Mod Menu's `ModMenuApi.getModConfigScreenFactory`.

### Mod Menu / Cloth on the version matrix
- Both are compile-time only, and the same builds are used for every version (as in damageblockswap, whose
  CI compiles its client code against them on 26.1-26.3). Their own `fabric.mod.json` accept every version
  of the matrix: Mod Menu 18.0.0 `"minecraft": ">1.26-"`, Cloth 26.1.154 `">=26.1-"`.
- The client code compiles against them on all five versions (local matrix below). **Corrected in the
  review fixes:** they do not *run* on 26.2/26.3 (both call `Minecraft.setScreen`, gone in 26.2), so the
  "accept every version" above only means the loader lets them in; see "Step 6 review fixes".
- **Not checked:** whether newer Mod Menu / Cloth builds exist for 26.2/26.3. Reading their Maven
  metadata was not allowed in this environment (no network for anything but Gradle). Bumping Cloth needs
  the save order re-checked (below).

### The settings screen edits this game's config file
- **What:** one Cloth category with an entry for every config key (`ConfigScreenTexts.SETTINGS`, which a
  unit test compares with `ConfigFile.KEYS`; the screen's `switch` throws for a key without an entry, so a
  new key without an entry fails as soon as the screen opens): toggles for the booleans, `startIntField`
  with the file's limits for `cooldownTicks` (>= 0) and `mobSearchRadius` (1..256), a string list for
  `ignoredDamageTypes`. Defaults from `SwapConfig.DEFAULTS`. Labels and tooltips translatable (en_us,
  ru_ru); a unit test checks both files have every key.
- **Save:** the saving runnable reads every entry's `getValue()` (since the review fixes; before, it relied
  on Cloth calling the save consumers first), builds one `SwapConfig` and calls the new
  public `ConfigAccess.save`: values normalized/clamped like the file's, written with `ConfigFile.save`,
  then applied:
  - a single player world (or a LAN world this game hosts; `getSingleplayerServer() != null`):
    `DamagePlayerSwap.reloadConfig(server)` on the server thread (`server.execute`), i.e. exactly what
    `/dps reload` does (including the log lines about unknown damage types);
  - otherwise (title screen, someone else's server): the file is read again at once (`loadConfig`), so the
    next single player world uses it. The client JVM's settings are not used by any other server.
- **On someone else's server** (dedicated, or a LAN guest: connected but no integrated server) the screen
  opens, with a yellow line saying that the server's own config file and `/dps` count there and that this
  screen changes the single player settings. Saving only writes the local file: nothing is sent to the
  server, so nothing can break there. Same approach as damageblockswap's note for remote servers.
- **`ConfigFile.save` keeps what the owner wrote:** unknown keys and own `_` comments stay (as on load);
  a wrongly typed value is replaced (the screen sets every key). A file that is not a JSON object is
  copied to `damageplayerswap.json.broken` before it is overwritten (the screen showed the defaults then;
  saving is an explicit request). A file from a newer mod version is rewritten as well (its keys are kept
  as unknown keys), unlike on load, again because saving is explicit.
- **Differences from damageblockswap:** there `Config` is a mutable static class the screen writes field
  by field and then `Config.save()`s, and the integrated server just sees the fields. Here `SwapConfig` is
  immutable and the server reads it on its own thread, so the screen goes through the file and the reload
  path instead of touching the server's settings from the render thread. No per-damage-type switches
  (damageblockswap has them): the string list edits the same setting, and the switches would be a new
  feature. No second tab (damageblockswap's swap map has no counterpart here).
- **Alternative:** set the static `SwapConfig` directly from the screen. Rejected: it would skip the
  file's normalization and the reload's log, and `/dps reload` would then read a different file than what
  is in use.

### `chatBroadcast`
- **What:** new boolean key, default `false`, layout version stays 1 (a 0.1.0 file gets the key added with
  its default on the next load, like `safeMobSpotCheck` before; unit test).
- **Rule (decided as asked):** `chatBroadcast = true` tells every player on the server about each swap,
  whatever `chatMessages` says. The swapped players still get exactly one line per swap: with
  `chatMessages` their own line ("You took damage and swapped places with B" / "A took damage and swapped
  places with you"), without it the broadcast line like everyone else. `chatBroadcast = false`: as in
  0.1.0, only the swapped players, and only with `chatMessages`. The logic is the pure `ChatRecipients`
  (unit tested), `SwapService.tell` only turns lines into texts.
- **Texts:** `swap.broadcast` "%s took damage and swapped places with %s." and, for a mob,
  `swap.broadcast_mob` "%s took damage and swapped places with a creature nearby: %s." (ru: "... меняется
  местами с существом рядом: %s"). A separate mob line because "с %s" plus a mob's name in the nominative
  reads badly in Russian, and "creature" instead of "mob" to avoid game slang.
- **Every player:** the online players without Fabric fake players, in every dimension, spectators
  included (they can read chat). Taken from the same `onlinePlayers` function as the partners.
- **Server log unchanged:** the lines are sent player by player with `ServerPlayer.sendSystemMessage`, not
  `PlayerList.broadcastSystemMessage`, which also copies each line into the server log (checked in
  damageblockswap on 26.1.2); the log keeps the existing `logging` lines only.
- **`/dps status`:** a new last line: "to every player on the server" (`chatBroadcast`), "only to the
  swapped players" (`chatMessages`), or "off". `/dps reload` needed no code: it reads the whole file
  through `ConfigFile.parse`, which now reads the key (gametest `realReloadReadsChatBroadcast` on the real
  file).
- **Gametests** use a messenger hook on the test's own `SwapService` (`setMessenger`) to see who gets
  which line; a mock player can't be a spectator, so the bystander is a player in the nether with
  `sameDimensionOnly` on (also shows that other dimensions are told): broadcast with and without
  `chatMessages` (every player exactly one line), no broadcast (the bystander gets nothing; both off:
  nobody), mob swap (the bystander's line names the mob).

### Server without the client libraries
- `ServerSideClassesTest` scans the compiled main classes: none refers to `net/minecraft/client`, Blaze3D,
  Cloth, Mod Menu, Fabric's client API or our `client` package, and no client class is in the main output.
- `-PnoClientLibs` leaves Mod Menu and Cloth out of the dev runs. `./gradlew runGameTest -PnoClientLibs`
  starts the dedicated gametest server without them (44-46 mods, no `cloth-*` in the list): the mod loads
  and all gametests pass. CI runs this step on every version of the matrix, after `build`.
- `localRuntime` still puts Cloth into the plain `build`'s gametest server (Mod Menu is skipped there,
  environment `client`), as in damageblockswap.
- **Not done:** starting the remapped jar on a real production server (Fabric server launcher). It needs
  a download, and in 26.x the dev classes are the jar's classes (unobfuscated), so the dev server above
  differs only in the classpath.

### Matrix run locally
- `./gradlew build -Pminecraft_version=X -Pfabric_api_version=Y` on 26.1, 26.1.1, 26.1.2 (0.155.3+26.1.2),
  26.2 (0.161.0+26.2) and 26.3 (0.167.0+26.3): all five built (client code included), 72 unit tests and
  48 gametests passed on each. `runGameTest -PnoClientLibs` passed on 26.1.2, 26.2 and 26.3.

## Step 6 review fixes

### Cloth 26.1 on Minecraft 26.2/26.3 (high 1)
- **Problem (confirmed with javap):** Cloth 26.1.154 calls `Minecraft.setScreen(Screen)` in
  `AbstractConfigScreen.quit` and `QuitSaveConsumer`; 26.2 and 26.3 have no such method (only
  `setScreenAndShow`, and `Gui.setScreen`). Cloth declares `"minecraft": ">=26.1-"`, so the loader accepts
  it there, our `ScreenOpener` opens the screen, and Esc or Save throws `NoSuchMethodError`.
- **What:** a runtime check before anything touches Cloth: `DamagePlayerSwapClient.clothProblem()` asks
  the pure `ClothCompatibility.usable(clothVersion, minecraftHasSetScreen)` (unit-tested). Without
  `Minecraft.setScreen` a Cloth whose version starts below 26.2 is refused: the key binding writes
  `config.old_cloth` (with the Cloth version) in the chat instead of opening the screen, and
  `ModMenuIntegration` returns Mod Menu's default factory (no "Config" button), like without Cloth.
  `setScreen` is looked up by reflection, so one jar answers correctly on every version. A version that
  does not start with two numbers is not judged (only the known bad builds are refused).
- **Alternative: `"breaks": {"cloth-config": "<26.2-"}` in the 26.2/26.3 jars** (filled in by
  `processResources`). Rejected: `breaks` stops the whole game from starting, while Cloth 26.1 may be
  installed for other mods whose screens the player never opens, and our swaps need no Cloth at all. The
  runtime check keeps the game running and says what is wrong.
- **Mod Menu 18.0.0** also calls `Minecraft.setScreen` (`ModMenuButtonWidget`, `MixinPauseScreen`). That
  breaks Mod Menu itself on 26.2+, whatever this mod does; nothing to guard here. README and
  `gradle.properties` now say both builds are for 26.1.x only.
- **Not verified:** whether Cloth/Mod Menu builds for 26.2/26.3 exist and run with our screen (no client
  was started, no network for their Maven metadata). The version rule assumes Cloth keeps naming builds
  after the Minecraft version, as 26.1.154 does.

### Save no longer depends on Cloth's call order (medium 2)
- **What:** the entries are kept in a map; the saving runnable builds the `SwapConfig` from their
  `getValue()` (`ValueHolder.getValue`, checked with javap on `BooleanListEntry`, `IntegerListEntry`,
  `AbstractListListEntry`). No save consumers any more (`AbstractConfigEntry.save` skips a null one,
  checked in the bytecode). The player's Cloth build may differ from the one compiled against, so the
  order of save consumers and runnable no longer matters, and the "re-check before bumping" note in
  `gradle.properties` is gone.

### Saving while a single player world closes (medium 3)
- **What, two parts:**
  - `ConfigAccess.save` sends the reload to the integrated server only while `server.isRunning()`;
    otherwise it reads the file right away (`loadConfig`), as on the title screen.
  - `SERVER_STARTING` reads the file again for every non-dedicated (integrated) server, so a save that
    raced with closing the world (the server's queue is dropped after `isRunning` turned false) is used by
    the next world. `SERVER_STARTING`, `isDedicatedServer`, `isRunning` checked on 26.1-26.3 / every cached
    fabric-lifecycle-events-v1. A dedicated server is unchanged (it read the file in `onInitialize`).
- **Alternative:** set the static config straight from the render thread. Rejected for the reason in step 6
  (it would skip the reload path and its log lines).

### Warnings about the saved values in the chat (medium 4)
- **What:** `ConfigAccess.save` takes an `IntConsumer`, called with the number of warnings when there are
  any: the reload's (config entries matching no damage type, as `/dps reload` counts them) plus the save's
  own (below). The screen hops back to the client thread (`minecraft.execute`) and shows
  `config.saved_with_warnings` ("... saved and applied with N warning(s) ...; see the log"). Only the count
  goes to the chat, like `/dps reload`'s reply; the lines are in the log.
- `IdFilter.normalize` only drops blanks and duplicates (nothing a player would miss), so it gets no
  warning; a malformed or unknown id is reported by the reload as before.

### `ScreenOpener` uses the field's declared type (nit 5)
- `Minecraft.class.getField("gui")`, `findVirtual(field.getType(), "setScreen", ...)`,
  `unreflectGetter(field)`: a `Gui` subclass put there by another mod no longer breaks the lookup.

### Saving over a newer file warns (nit 6)
- `ConfigFile.save(path, config, warnings)` adds a warning when it rewrites a file with a higher
  `configVersion` (and when it kept a broken file as `.broken`); `ConfigAccess` logs it and counts it in
  the chat line above. The rewrite itself stays (step 6: saving is an explicit request). Unit tests.

### Key order of the screen (nit 7)
- New unit test `theScreenShowsTheKeysInTheFilesOrder`: the keys of `ConfigFile.render` (Gson keeps the
  order) equal `ConfigScreenTexts.SETTINGS` as a list, not only as a set.

### Test gaps named in the review
- Added: unit test for `ConfigAccess.normalized` (the screen's normalization and clamping, split out of
  `save` for it), `ClothCompatibilityTest`, the save-warning tests.
- **Not added:** a gametest of the production broadcast path through `server.getPlayerList().getPlayers()`
  with the `FakePlayer` filter. The chat gametests give their `SwapService` their own player list on
  purpose: gametests run side by side on one server, and the real list would hold the other tests' mock
  players (flaky counts). The production list function is one line (`getPlayers()` minus `FakePlayer`);
  left as is.
- **Not possible here:** running the client part (screen, Mod Menu, key binding, the no-Cloth and old-Cloth
  branches): it needs a Minecraft client. Compiled on all five versions only.

### Matrix run locally
- `./gradlew build` and `./gradlew runGameTest -PnoClientLibs` with `-Pminecraft_version`/`-Pfabric_api_version`
  as in CI on 26.1, 26.1.1, 26.1.2 (0.155.3+26.1.2), 26.2 (0.161.0+26.2) and 26.3 (0.167.0+26.3): all ten
  runs passed, client code compiled on each, 48 gametests passed in every run, 81 unit tests passed.

## Short chat line (0.2, user request)
- All swap chat lines (`swap.player`, `swap.partner`, `swap.mob`, `swap.broadcast`, `swap.broadcast_mob`) are now the same
  short text `Swap: A ⇄ B` (ru: `Обмен: A ⇄ B`), A = the player who took damage, B = the partner (player or mob).
  The five keys stay, so recipients and tests are unchanged and a datapack/resource pack can still style them apart.

## Step 9: damage types as switches on the settings screen (0.2.0)

### A collapsed section of switches instead of a text list
- `ignoredDamageTypes` was a Cloth string list (`startStrList`). It is now `entry.startSubCategory(...)`
  (collapsed by default) holding one `startBooleanToggle` per common damage type. A switch means "this
  damage type causes a swap": on by default, off = its id is in `ignoredDamageTypes`. User decision.
- The mapping lives in `DamageTypeToggles` (main source set, no Minecraft or Cloth types, unit-tested):
  `swapStates(list)` (switch states), `otherEntries(list)` (what no switch stands for), `apply(list, states)`
  (the list to save). `apply` keeps the original entries in their order, drops switched types that are on
  again and appends newly switched-off types in the screen's order, so untouched switches save the same
  (normalized) list.
- The file format does not change (0.1 compatibility): still a JSON list of ids and `#tags`.
- Alternatives: a multi-select / "add entry" list (rejected by the user), a dropdown per entry (same
  problem: the player has to know ids).

### Which damage types get a switch
- 31 common types a player may want to turn off, all checked in `data/minecraft/damage_type/` of the
  26.1.2 jar: fall, in_fire, on_fire, lava, hot_floor, cactus, sweet_berry_bush, drown, starve, in_wall,
  fly_into_wall, freeze, lightning_bolt, explosion, player_explosion, magic, wither, mob_attack,
  player_attack, arrow, trident, fireball, thorns, falling_anvil, falling_block, stalagmite,
  falling_stalactite, cramming, dragon_breath, sonic_boom, generic. The proposal's "anvil" is
  `falling_anvil` in the registry. One id per switch (pairs such as explosion/player_explosion are two
  switches): a switch standing for several ids would have no clear state when only some are listed.
- Left out (rarer or covered by the death rule): campfire, dry_out, ender_pearl, indirect_magic, wither_skull,
  mob_projectile, spit, wind_charge, fireworks, unattributed_fireball, thrown, sting, spear, mace_smash,
  mob_attack_no_aggro, bad_respawn_point, outside_border, generic_kill. They can still be put in the file.
- New gametest `settingsScreenDamageTypesExist` checks every switch id (and the void) in the damage type
  registry, so the version matrix catches a type renamed or removed in 26.2/26.3.

### The void: a locked switch
- `minecraft:out_of_world` is shown as the last row, off, with "Always ignored" instead of Yes/No and a
  tooltip. Cloth 26.1.154 supports disabled entries: `FieldBuilder.setRequirement(Requirement)` sets the
  entry's enable requirement, `DynamicEntryListWidget.Entry.tick()` evaluates it (`SubCategoryListEntry.tick`
  ticks its children) and `BooleanListEntry` sets its button `active = isEditable()`, which is false when
  the entry is not enabled. `setEditable(false)` is also called so the button is inactive from the first
  frame, before the first tick. Checked with javap on the 26.1.154 jar; this needs no text-only fallback.
- The void row is not part of the save: `apply` ignores it, and `minecraft:out_of_world` or
  `#damageplayerswap:ignored` in the list are "other entries", kept as they are. The screen never adds them
  back if a player removed them from the file by hand: the void never swaps anyway, because a player below
  the bottom of the world is never swapped (`WorldBottom`, step 5), and the out-of-world damage only
  happens 64 blocks below it.
- **Review fix (wording):** the claim "never swaps" was too strong. If the tag entry is removed by hand,
  `/damage @s 1 minecraft:out_of_world` (or another mod's damage) above the bottom of the world can still
  swap. The row now says "Ignored" and the tooltip says it is in the tag and that nobody is swapped below
  the world; it no longer promises more. The README/design statements about `WorldBottom` were already
  accurate.

### Tags and unknown entries
- **Review fix:** when the list holds a tag other than `#damageplayerswap:ignored` (`coveringTags`), the
  section shows a yellow warning line that the switches do not account for it (a switch may read On while
  the tag ignores the type). Still no expansion of tags, for the reason below.
- Entries without a switch (tags like `#minecraft:is_fire`, other mods' ids, malformed entries) are kept in
  their place; the section lists them in a grey line ("Also in the list, kept as they are: ...").
- Tags are not expanded into switches: which types a tag holds is only known in a world (datapacks can
  change it), and the screen may be open on the title screen. So a switch only shows whether its own id is
  listed. A tag that covers a switched type (`#minecraft:is_fire` and `lava`) does not break saving: the
  switch shows on, switching it off adds `minecraft:lava` next to the tag, switching it on again removes
  only the id; the tag still ignores lava in game. The tooltip and the grey line say that file entries
  still apply. Alternative (resolving tags through the integrated server's registry) rejected: not
  available on the title screen or on a remote server, and it would make the switch state depend on
  where the screen was opened.
- Input is normalized like the file (`IdFilter.normalize`: case, missing `minecraft:`, duplicates), so
  `"FALL"` in the file shows the fall switch off and is saved as `minecraft:fall`, once.

### Matrix run locally
- `./gradlew build` and `./gradlew runGameTest -PnoClientLibs` on 26.1, 26.1.1, 26.1.2 (0.155.3+26.1.2),
  26.2 (0.161.0+26.2) and 26.3 (0.167.0+26.3): all ten runs passed, client code compiled on each,
  91 unit tests and 49 gametests (including `settingsScreenDamageTypesExist`) passed in every run.
- **Not possible here:** opening the screen (collapsed section, locked void row, tooltips) needs a
  Minecraft client; the Cloth behaviour was checked against the 26.1.154 bytecode only.

## Step 9 review fixes

- **Stale snapshot (fixed):** the saving runnable now re-reads `ConfigAccess.current()` for the "other
  entries", so a `/dps reload` or hand edit while the screen is open is not overwritten for those entries.
  The switches themselves still write the state shown on the screen (the user's last view).
- **Cloth API (checked with javap on 26.1.154):** `FieldBuilder.setRequirement(Requirement)` (final,
  public), `AbstractConfigListEntry.setEditable/isEditable` and `BooleanListEntry` setting
  `Button.active = isEditable()` all exist. Against another Cloth build a `LinkageError` is now caught
  around `ClothConfigScreen.create` (`DamagePlayerSwapClient.createScreen`, used by the key binding and by
  Mod Menu): a chat line (`cloth_mismatch`) and a stderr line, no crash. The logger is not used because
  I did not check whether slf4j is on the client compile classpath; stderr avoids the question.
- **Wiring test (not done):** `toConfig` is a few lines of `getValue()` calls that need Cloth entries; a
  client unit test would need Cloth on the test classpath (it is `clientCompileOnly`). The pure part
  (`apply`) is tested; the wiring is covered by compilation and needs a manual check in a client.
- **Hiding switches whose id is missing in the registry (not done):** it would make the screen depend on an
  open world (not available on the title screen). The `settingsScreenDamageTypesExist` gametest on the
  version matrix is the guard; a type renamed later is fixed by changing `TYPES`.
- **Tooltip about types without a switch (fixed):** the section hint now names mob projectiles, spit, wind
  charge and sting as file-only. The "Click to unfold" wording (item 8) is left as is.
- **Not verifiable without a client:** how the collapsed section, the locked void row and the new warning
  line look and behave.
