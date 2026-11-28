# Damage Player Swap: design

A small Fabric mod (Minecraft 26.1 - 26.3, Java 25), server-side. Vanilla clients can join.

## Behaviour

- When a player takes damage, they swap positions with a random **other player** on the server.
  Both players are teleported in the same tick: each goes to the other's position, dimension included.
- **Death:** if the damage killed the player (health <= 0 after the hit), no swap.
- Eligible partners: other players that are alive, not spectators, and (setting) optionally in the
  same dimension only. If there is no eligible partner, see "Mob fallback".
- **Mob fallback** (what makes it work in single player): if no other player is eligible, swap with a
  random living non-player entity within `mobSearchRadius` blocks in the same dimension. The mob goes to
  the player's position, the player to the mob's position. Bosses and other entities in the entity type
  tag `damageplayerswap:never_swap` are never picked.
- After a swap: reset fall distance and velocity of both, dismount both (a passenger/vehicle swap would
  break), keep each one's own facing (yaw/pitch) unless the setting says otherwise. No damage must come
  from the swap itself (check fall damage on landing, suffocation inside blocks: put the entity on a
  safe spot if the target position is inside a solid block, use the same position the other one stood on).
- Teleports must not retrigger a swap (no recursion).

## Settings (config/damageplayerswap.json, `/dps reload`)

| key | default | meaning |
|---|---|---|
| `enabled` | true | master switch |
| `ignoredDamageTypes` | `["#damageplayerswap:ignored"]` | damage types (ids or #tags) that do NOT cause a swap. Default tag: drowning, starving, freezing, suffocation (in wall), cramming, the void, world border, /kill, fire tick (on_fire) and other repeating or administrative damage |
| `cooldownTicks` | 20 | min ticks between two swaps caused by the same player; 0 = no cooldown (optional) |
| `sameDimensionOnly` | false | only swap with players in the same dimension |
| `mobFallback` | true | swap with a nearby mob when no other player is eligible |
| `mobSearchRadius` | 64 | blocks |
| `keepFacing` | true | each entity keeps its own yaw/pitch |
| `chatMessages` | true | tell the two players (and the mob case) what happened |
| `logging` | true | log swaps |

Config is JSON, normalized on load, with a `configVersion`; bad file keeps defaults and logs loudly.
Damage type filter works like in the sister mod damageblockswap (ids and #tags, unknown ids warned about).

## Commands (permission level 2)

`/dps status` (enabled, cooldown, eligible players), `/dps pause`, `/dps resume` (not saved),
`/dps reload`, and for everyone nothing else. All text translatable with fallback, en_us + ru_ru.

## Out of scope for v0.1

In-game settings screen (Mod Menu/Cloth), per-player opt-out, swapping inventories/health.

## Quality bar

- Pure logic (damage filter, partner choice, cooldown, config parsing) in classes without Minecraft
  bootstrap so JUnit tests cover them.
- Gametests (src/gametest) for: swap of two mock players, dead player not swapped, cooldown,
  ignored damage type, mob fallback with one player, never_swap entity type, no recursion.
- CI matrix on Minecraft 26.1, 26.1.1, 26.1.2, 26.2, 26.3 like damageblockswap
  (`-Pminecraft_version=X -Pfabric_api_version=Y`: 26.1*: 0.155.3+26.1.2, 26.2: 0.161.0+26.2, 26.3: 0.167.0+26.3).
- Known API move: from 26.2 `Minecraft.setScreen` moved to `Minecraft.gui` (client only, not used here).
