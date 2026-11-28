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

### Version differences found (not used by the mod)
- 26.3 moved the `EntityType.MINECART`, `PIG`, ... constants to a new class `EntityTypes`. The gametests
  look entity types up by id in `BuiltInRegistries.ENTITY_TYPE` instead, which works in all versions; no
  MethodHandle bridge was needed.
