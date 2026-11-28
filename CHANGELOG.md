# Changelog

## Unreleased
- Project scaffold.
- Core: taking damage swaps the player with a random other player (same tick, dimension included),
  no swap on a lethal hit, per-player cooldown, ignored damage types (ids and #tags, default tag
  `damageplayerswap:ignored`), `sameDimensionOnly`, `keepFacing`, fall distance and velocity reset,
  dismount, safe spot when the target is inside blocks, no recursive swaps.
- Review fixes: no fall damage when swapped into the air (until landing); crouching pose at the target;
  pose is set only after both teleports went through; fallback spots avoid lava, fire and harmful blocks;
  `minecraft:wither` added to the default ignored tag; a pause ends when the server stops; the config
  rewrite keeps unknown keys, own `_` comments and wrongly typed values as written.
- Mob fallback: with no eligible player, swap with a random living mob within `mobSearchRadius` in the
  same dimension; entity type tag `damageplayerswap:never_swap` (ender dragon, wither, armor stand,
  mannequin); the mob is fall protected too.
- Commands `/dps status|pause|resume|reload` (alias of `/damageplayerswap`, permission level 2); pause is
  not saved; a reload of a broken file keeps the current settings.
- Chat messages for swaps (`chatMessages`), translatable with English fallback, `en_us` and `ru_ru`.
- Mob swaps are logged with the mob's type (`logging`).
- Review fixes: a mob swap never puts the player in, on or above lava or other harmful blocks, above the
  void or with the head under water, and never leaves the player or the mob stuck in blocks; up to 16
  random nearby mobs are tried; the player takes a shulker's exact spot; bare `/dps` shows the status;
  clearer `/dps status` player count.
- Config file `config/damageplayerswap.json` with `configVersion`, normalized on load; a broken file
  keeps the defaults and is reported loudly in the log.
- Supported Minecraft versions: 26.1, 26.1.1, 26.1.2, 26.2 and 26.3, one jar per version
  (`damageplayerswap-<version>+<Minecraft>.jar`), built against it, tested on it (unit tests and
  gametests) and accepting only that exact Minecraft version and at least the Fabric API it was tested
  with.
- Release workflow: runs the whole build matrix first and publishes the release, with all jars, only if
  every version passed; names the release "Damage Player Swap" (was the sister mod's name).
- Gametests: a real hit on the player during a mob swap does not cause another swap; a player who
  leaves loses their cooldown and pending hit.
- README: requirements, installation (server only, vanilla clients need nothing), building.
- No fall protection any more: fall distance is kept through a swap and the landing after it hurts as
  usual (`FallProtection` removed).
- The mob's spot is no longer checked by default: new setting `safeMobSpotCheck` (default `false`) turns
  the safety check of step 2 back on. Only `never_swap` entity types (bosses) are excluded by default.
- The default ignored tag `damageplayerswap:ignored` holds only the void (`minecraft:out_of_world`);
  drowning, fire, cactus, suffocation, starving, the world border etc. now swap. `generic_kill` (`/kill`)
  was removed: it kills, and lethal hits never swap.
- Gametests: no swap on death by a melee hit, by falling or by a cactus at low health; a player saved by a
  totem of undying is swapped; fall damage after a swap is not prevented; mob spot unchecked by default.
- Review fixes: also with `safeMobSpotCheck` off, a mob is never swapped into blocks (an iron golem into
  the player's narrow hole) and the player never into blocks at the mob's spot: such a mob is skipped
  and another one nearby is tried (up to 16), as with the check on. The death gametests now show that a
  lethal hit is never even noted. Design and README name all mob exclusions (dead mobs, own mount) and
  that a falling player swapped onto the ground takes the fall damage gathered so far.
