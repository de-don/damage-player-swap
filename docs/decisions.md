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

### Default ignored damage types (`#damageplayerswap:ignored`)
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

### Fall damage after being swapped into the air (MAJOR, fixed)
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
