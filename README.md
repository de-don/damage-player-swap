# Damage Player Swap

A server-side Fabric mod for Minecraft 26.1 - 26.3 (Java 25). Vanilla clients can join.

Every time a player takes damage, they swap places with a random other player on the server, in the
same tick, dimension included. Work in progress; the full plan is in `docs/design.md`.

## What works so far

- Taking damage swaps you with a random other player who is alive and not a spectator.
- No swap if the hit killed you (a totem of undying counts as surviving).
- Both keep their own view direction (`keepFacing`), fall distance and velocity are reset, nobody keeps
  riding anything. You take the other player's spot crouching or crawling if they were crouching or
  crawling there; only if it would put you inside blocks are you moved to the nearest free spot without
  lava, fire or other harmful blocks.
- No fall damage from the swap: if the other player was in the air (flying, gliding, jumping), your
  landing after the swap does not hurt.
- Repeating or administrative damage does not swap (see `ignoredDamageTypes`).
- A player can cause at most one swap per `cooldownTicks`, and takes part in at most one swap per tick.

Not yet: the mob fallback (single player), chat messages and the `/dps` commands.

## Config

`config/damageplayerswap.json`, created on first start. Unknown or wrong values are reported in the log
and fall back to their defaults; a file that is not valid JSON is left untouched and all defaults are used
(with a big error in the log).

| key | default | meaning |
|---|---|---|
| `enabled` | `true` | master switch |
| `ignoredDamageTypes` | `["#damageplayerswap:ignored"]` | damage type ids or `#tags` that do NOT cause a swap. `[]` = every damage swaps |
| `cooldownTicks` | `20` | min ticks between two swaps caused by the same player; `0` = no cooldown |
| `sameDimensionOnly` | `false` | only swap with players in the same dimension |
| `mobFallback` | `true` | (not used yet) swap with a nearby mob when no player is eligible |
| `mobSearchRadius` | `64` | (not used yet) blocks, 1..256 |
| `keepFacing` | `true` | each player keeps their own yaw/pitch |
| `chatMessages` | `true` | (not used yet) tell the players what happened |
| `logging` | `true` | log every swap |

The damage type tag `damageplayerswap:ignored` (changeable by a datapack) holds: drowning, starving,
freezing, suffocation in a wall, cramming, the void, the world border, `/kill`, burning (`on_fire`),
the wither effect (`wither`) and drying out.

## Building

`./gradlew build` builds the jar and runs the unit tests and the gametests.
