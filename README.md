# Damage Player Swap

A server-side Fabric mod for Minecraft 26.1 - 26.3 (Java 25). Vanilla clients can join. Installed on a
client as well, it adds an optional settings screen.

Every time a player takes damage, they swap places with a random other player on the server, in the
same tick, dimension included. Alone (or in single player) you swap with a random nearby mob instead.

## Requirements

- Minecraft 26.1, 26.1.1, 26.1.2, 26.2 or 26.3. There is one jar per version
  (`damageplayerswap-<mod version>+<Minecraft version>.jar`), built against that version and tested on
  it; it refuses to load on any other version.
- Fabric Loader 0.19.3 or newer
- Fabric API, at least the version the jar was tested with: 0.155.3+26.1.2 for all three 26.1.x jars
  (that Fabric API also runs on 26.1 and 26.1.1), 0.161.0+26.2 for 26.2, 0.167.0+26.3 for 26.3. Older
  Fabric API builds are refused by the loader with a message naming the version needed.
- Java 25
- Optional, client only, for the settings screen: [Cloth Config](https://modrinth.com/mod/cloth-config)
  and [Mod Menu](https://modrinth.com/mod/modmenu), each in a build made for your Minecraft version. The
  mod is built against Cloth Config 26.1.154 and Mod Menu 18.0.0, which are for 26.1.x only: on 26.2 and
  26.3 they would crash when a screen closes (Minecraft moved `setScreen`), so there the mod does not
  open its screen with a Cloth Config 26.1.x and says so in the chat. Whether Cloth Config and Mod Menu
  builds for 26.2/26.3 work with the screen has not been tried in a running game. The mod works without
  them.

## Installation

Pick the jar for your exact Minecraft version and put it and Fabric API into the `mods` folder of the
**server**. Players don't need the mod: it
runs only on the server, and vanilla clients (without Fabric) can join and get swapped like everyone
else. In single player, put it into your own `mods` folder (the integrated server runs it).

The client part is optional. With the mod in your own `mods` folder you also get the settings screen
(needs Cloth Config) and the chat lines in your own language instead of English. Without Cloth Config or
Mod Menu nothing breaks: you just have no screen, or no "Config" button.

## Features

- Taking damage swaps you with a random other player who is alive and not a spectator.
- No swap if the hit killed you, whatever killed you (a totem of undying counts as surviving: you are
  swapped).
- Both keep their own view direction (`keepFacing`), velocity is reset, nobody keeps riding anything.
  You take the other player's spot crouching or crawling if they were crouching or crawling there; only
  if it would put you inside blocks are you moved to the nearest free spot without lava, fire or other
  harmful blocks.
- Fall damage is not prevented: your fall distance is kept through the swap, and if the other player
  was in the air (flying, gliding, jumping), you fall from there and the landing hurts as usual. If you
  were falling and the other one stood on the ground, the fall you had gathered hurts right there.
- Every kind of damage swaps (fire, cactus, drowning, suffocation, ...) except falling out of the world
  into the void (see `ignoredDamageTypes`).
- Nobody is swapped into the void: a player whose feet are below the bottom of the world (below the
  lowest block height of their dimension) is never swapped, whatever hit them (an arrow, fire, ...),
  neither with a player nor with a mob. Swapping onto a spot above the void (a bridge, a flying player)
  is allowed; with `safeMobSpotCheck` on, a mob above the void is skipped.
- A player can cause at most one swap per `cooldownTicks`, and takes part in at most one swap per tick.
- **Mob fallback** (works in single player): if there is no other player to swap with, you swap with a
  random living mob within `mobSearchRadius` blocks in your dimension: the mob goes to your spot, you to
  its spot. Never picked: bosses and other entity types in the tag `#damageplayerswap:never_swap`
  (ender dragon, wither, armor stand, mannequin; a datapack can add more), your own mount, dead mobs.
  The mob's spot is not checked: a strider on lava or a squid in deep water is a partner like any
  other. Only a mob that would be stuck in blocks at your spot (an iron golem when you stand in a narrow
  hole), or at whose spot you would be, is skipped for another one. With `safeMobSpotCheck` on, only a
  mob whose spot is also safe for you is picked: not in, on or above lava, fire or other harmful blocks,
  not above the void, not with your head under water. If no mob nearby fits, nothing happens. Tamed,
  named and leashed mobs can be picked (a leash breaks when its mob is moved away).
- Chat messages tell the swapped players what happened (`chatMessages`). With `chatBroadcast` every
  player on the server is told about each swap ("Swap: A ⇄ B"); nobody gets
  two lines about one swap. Every swap is logged (`logging`). Texts are in English and Russian; players
  with a vanilla client see English.

## Commands

Operators only (permission level 2). `/dps` is short for `/damageplayerswap`.

| command | what it does |
|---|---|
| `/dps status` (or just `/dps`) | on / off / paused, how many players are in play (all dimensions), cooldown, mob fallback, who gets chat messages |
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
| `safeMobSpotCheck` | `false` | mob fallback only picks a mob whose spot is safe for you (no lava, fire, void, water over the head) |
| `keepFacing` | `true` | each player (or mob) keeps their own yaw/pitch |
| `chatMessages` | `true` | tell the swapped players what happened |
| `chatBroadcast` | `false` | tell every player on the server about each swap, whatever `chatMessages` says (see below) |
| `logging` | `true` | log every swap |

Chat messages about a swap:

| `chatMessages` | `chatBroadcast` | the two swapped players | everybody else |
|---|---|---|---|
| `true` | `false` | their own line ("Swap: A ⇄ B") | nothing |
| `true` | `true` | their own line | "Swap: A ⇄ B" |
| `false` | `true` | "Swap: A ⇄ B" | "Swap: A ⇄ B" |
| `false` | `false` | nothing | nothing |

A is the player who took damage, B the other player (or the mob's name). The message is the same short
line for everyone; the Russian one reads "Обмен: A ⇄ B". The server log is not affected (that is `logging`).

The damage type tag `damageplayerswap:ignored` (changeable by a datapack) holds only the void
(`minecraft:out_of_world`), the damage a player takes when falling out of the world. Other damage there
does not swap either, nor does removing the void from this tag: below the bottom of the world nobody is
swapped (that would drop the partner into the void). `/kill` needs no entry: it kills, and a hit that
kills never swaps.

## Settings screen (optional)

On a client that has this mod and Cloth Config:

- with Mod Menu: Mods, Damage Player Swap, the "Config" button;
- without Mod Menu: set a key for "Damage Player Swap settings" in Options, Controls (Miscellaneous; no
  key by default) and press it in game.

The screen has every setting of the config file, with a tooltip each. Damage types are a collapsed
section, "Damage types that swap": unfold it and switch off the damage that should not swap you (fall,
fire, lava, drowning, explosions, mob and player attacks, arrows and other common types). Falling out of
the world is listed but always ignored. The file still takes any damage type id or `#tag`; entries the
screen has no switch for (tags such as `#minecraft:is_fire`, other mods' damage types) are kept as they
are when you save, and a tag is not shown as switches (a switch only says whether its own id is listed).
The screen saves to this game's
`config/damageplayerswap.json`. In a single player world (or a LAN world you host) the new settings
apply as soon as you save, like `/dps reload`. On someone else's server the screen says so: there the
server's own config file and `/dps` count, and the screen only changes your single player settings. To
change a dedicated server, edit its config file and run `/dps reload`.

If something you saved is not usable (for example a damage type that does not exist), the chat says how
many warnings there were; the details are in the log. Every single player world reads the config file
when it starts, so what you saved is used even if you saved while the world was closing.

## Building

`./gradlew build` builds the jar and runs the unit tests (pure logic: config, damage filter, partner and
mob choice, cooldown, safe spots) and the gametests (a real dedicated test server with mock players:
swaps, deaths by a hit, a fall and a cactus, the totem of undying, cooldown, ignored damage, fall
damage after a swap, mob fallback with and without `safeMobSpotCheck`, `never_swap`, no swap below the
world, no recursion, chat lines with and without `chatBroadcast`, commands). The settings screen is
compiled on every version but not opened by any test.

`./gradlew runGameTest -PnoClientLibs` runs the gametests without Mod Menu and Cloth Config on the
server, as on a real server (CI does this too).

This builds `build/libs/damageplayerswap-<mod version>+26.1.2.jar` for the default version of
`gradle.properties`. Another Minecraft version: `./gradlew build -Pminecraft_version=<version>
-Pfabric_api_version=<Fabric API>`, with the pairs listed in the matrix of
`.github/workflows/build.yml`. CI builds and tests every version of that matrix; a tag `v<version>`
publishes a release with one jar per version, only if all of them passed.

## License

CC0-1.0
