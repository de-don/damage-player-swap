# Changelog

## 0.2.0

### Chat
- New setting `chatBroadcast` (default `false`): every player on the server is told about each swap
  ("Swap: A ⇄ B"; with a mob, B is its name), whatever
  `chatMessages` says. Each swapped player still gets exactly one line: their own one if `chatMessages`
  is on, otherwise the broadcast line. With `false` nothing changes: only the swapped players are told,
  if `chatMessages` is on. The server log is unchanged.
- `/dps status` says who gets chat messages about swaps; `/dps reload` reads the new setting. A 0.1.0
  config file gets the key added with its default.

### Optional settings screen
- Installed on a client too, the mod adds a settings screen (needs Cloth Config) with every setting of
  the config file, tooltips in English and Russian. Open it from Mod Menu ("Config") or with a key
  binding (Options, Controls, "Damage Player Swap settings"; no key by default).
- In single player (or a LAN world you host) saving applies the settings at once, like `/dps reload`. On
  someone else's server the screen says that the server's own config counts there; it only changes the
  local file. Values that are not usable (a damage type that does not exist, ...) are reported in the
  chat with the number of warnings; details in the log. Every single player world reads the config file
  when it starts.
- Damage types are a collapsed section ("Damage types that swap") with one switch per common damage type
  (fall, fire, lava, drowning, explosions, mob and player attacks, arrows, ...; names in English and
  Russian): on = that damage causes a swap, off = it doesn't. Falling out of the world (the void) is shown
  but always ignored and cannot be switched on. The config file is unchanged: `ignoredDamageTypes` still
  takes damage type ids and `#tags`, and the screen keeps entries it has no switch for (tags such as
  `#damageplayerswap:ignored` or `#minecraft:is_fire`, other mods' damage types) as they are.
  The section warns when the list holds tags that may also cover the switches.
- On Minecraft 26.2 and 26.3 the screen is not opened with a Cloth Config made for 26.1 (it would crash
  the game when the screen closes); the chat says why. Cloth Config and Mod Menu need builds for your
  Minecraft version.
- Still a server-side mod: servers need nothing on the clients, vanilla clients join as before, and
  without Cloth Config or Mod Menu the mod runs as before (no screen, no crash). CI also runs the
  gametests on a server without them.

## 0.1.0

First release. Server-side Fabric mod; vanilla clients can join.

### Swaps
- Taking damage swaps the player with a random other player who is alive and not a spectator: both are
  teleported in the same tick, each to the other's spot, dimension included (`sameDimensionOnly` keeps
  swaps within one dimension).
- No swap if the hit killed the player, whatever the damage type (melee, fall, cactus, `/kill`, ...). A
  player saved by a totem of undying survived and is swapped.
- No swap for a player below the bottom of the world (below the lowest block height of their
  dimension), whatever hit them, so nobody is swapped into the void.
- Ignored damage types (`ignoredDamageTypes`, ids and `#tags`): by default the tag
  `#damageplayerswap:ignored`, which holds only the void (`minecraft:out_of_world`). Every other damage
  type (fire, cactus, drowning, suffocation, starving, the world border, ...) swaps.
- After a swap: velocity reset, both dismounted, each keeps their own facing (`keepFacing`), the pose
  (crouching, crawling) is taken over at the target. Only if the target spot would put the entity
  inside blocks is it moved to the nearest free spot without lava, fire or other harmful blocks.
- No fall protection: fall distance is kept through a swap and a landing after it hurts as usual.
- Per-player cooldown (`cooldownTicks`, default 20); a player takes part in at most one swap per tick,
  and hits during a swap never cause another swap. A player who leaves loses their cooldown and any
  pending hit.

### Mob fallback
- With no eligible player (alone, single player), the player swaps with a random living mob within
  `mobSearchRadius` blocks (default 64) in the same dimension (`mobFallback`).
- Never picked: entity types in the tag `#damageplayerswap:never_swap` (ender dragon, wither, armor
  stand, mannequin; a datapack can add more), dead mobs, the player's own mount.
- The mob's spot is not checked for danger by default; a mob where the player or the mob would be stuck
  in blocks is skipped and another one tried (up to 16). `safeMobSpotCheck` (default off) picks only mobs
  whose spot is also safe for the player (no lava, fire, harmful blocks, void, water over the head). The
  player takes a shulker's exact spot.

### Commands, config, texts
- `/dps status|pause|resume|reload` (alias of `/damageplayerswap`, permission level 2); bare `/dps` shows
  the status. A pause is not saved and ends when the server stops; a reload of a broken file keeps the
  current settings.
- Config file `config/damageplayerswap.json` with `configVersion`, normalized on load (unknown keys,
  own `_` comments and wrongly typed values are kept as written); a broken file keeps the defaults and is
  reported loudly in the log.
- Chat messages for swaps (`chatMessages`) and logging (`logging`, with the mob's type for mob swaps).
  Texts in English and Russian (`en_us`, `ru_ru`), English fallback for vanilla clients.

### Versions and builds
- Minecraft 26.1, 26.1.1, 26.1.2, 26.2 and 26.3, one jar per version
  (`damageplayerswap-<version>+<Minecraft>.jar`), built and tested (unit tests and gametests) on that
  version, accepting only that exact Minecraft version and at least the Fabric API it was tested with.
- The release workflow builds the whole matrix and publishes the release with all jars only if every
  version passed.
