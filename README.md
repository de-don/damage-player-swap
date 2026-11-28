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
- **Mob fallback** (works in single player): if there is no other player to swap with, you swap with a
  random living mob within `mobSearchRadius` blocks in your dimension: the mob goes to your spot, you to
  its spot. Never picked: bosses and other entity types in the tag `#damageplayerswap:never_swap`
  (ender dragon, wither, armor stand, mannequin; a datapack can add more), your own mount, dead mobs.
  Only a mob whose spot is safe for you is picked: not in, on or above lava, fire or other harmful
  blocks, not above the void, not with your head under water, and with room for both of you; if no mob
  nearby is safe, nothing happens. Tamed, named and leashed mobs can be picked (a leash breaks when its
  mob is moved away).
- Chat messages tell the swapped players what happened (`chatMessages`); every swap is logged (`logging`).
  Texts are in English and Russian; players with a vanilla client see English.

## Commands

Operators only (permission level 2). `/dps` is short for `/damageplayerswap`.

| command | what it does |
|---|---|
| `/dps status` (or just `/dps`) | on / off / paused, how many players are in play (all dimensions), cooldown, mob fallback |
| `/dps pause` | stop swapping until `/dps resume` or until the server stops (not saved) |
| `/dps resume` | swap again |
| `/dps reload` | read the config file again; a file that is not valid JSON keeps the current settings |

## Config

`config/damageplayerswap.json`, created on first start, re-read by `/dps reload`. Unknown or wrong values are reported in the log
and fall back to their defaults; a file that is not valid JSON is left untouched and all defaults are used
(with a big error in the log).

| key | default | meaning |
|---|---|---|
| `enabled` | `true` | master switch |
| `ignoredDamageTypes` | `["#damageplayerswap:ignored"]` | damage type ids or `#tags` that do NOT cause a swap. `[]` = every damage swaps |
| `cooldownTicks` | `20` | min ticks between two swaps caused by the same player; `0` = no cooldown |
| `sameDimensionOnly` | `false` | only swap with players in the same dimension |
| `mobFallback` | `true` | swap with a random nearby mob when no player is eligible |
| `mobSearchRadius` | `64` | blocks, 1..256, for the mob fallback |
| `keepFacing` | `true` | each player (or mob) keeps their own yaw/pitch |
| `chatMessages` | `true` | tell the swapped players what happened |
| `logging` | `true` | log every swap |

The damage type tag `damageplayerswap:ignored` (changeable by a datapack) holds: drowning, starving,
freezing, suffocation in a wall, cramming, the void, the world border, `/kill`, burning (`on_fire`),
the wither effect (`wither`) and drying out.

## Building

`./gradlew build` builds the jar and runs the unit tests and the gametests.
