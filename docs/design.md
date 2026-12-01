# Damage Player Swap: design

A small Fabric mod (Minecraft 26.1 - 26.3, Java 25), server-side. Vanilla clients can join. Optional client
part (0.2.0): a settings screen, see "Client (optional)".

## Behaviour

- When a player takes damage, they swap positions with a random **other player** on the server.
  Both players are teleported in the same tick: each goes to the other's position, dimension included.
- **Death:** if the damage killed the player (health <= 0 after the hit), no swap, whatever the damage
  type (melee, fall, cactus, `/kill`, ...). A player saved by a totem of undying survived and is swapped.
- Eligible partners: other players that are alive, not spectators, and (setting) optionally in the
  same dimension only. If there is no eligible partner, see "Mob fallback".
- **Mob fallback** (what makes it work in single player): if no other player is eligible, swap with a
  random living non-player entity within `mobSearchRadius` blocks in the same dimension. The mob goes to
  the player's position, the player to the mob's position. Bosses and other entities in the entity type
  tag `damageplayerswap:never_swap` are never picked; besides that, only dead mobs and the player's own
  mount (or anything riding along with the player) are left out. The mob's spot is not checked for
  safety by default (`safeMobSpotCheck` false): lava, void, water are the player's problem, like at
  another player's spot. A mob is skipped (another one is tried) only if the player or the mob would be
  stuck inside blocks with no free spot nearby (see "No suffocation" below). With `safeMobSpotCheck`
  true, only a mob whose spot is also safe for the player (no lava/fire/harmful blocks in or under it, no
  fall into lava or the void, eyes not under water) is picked.
- After a swap: reset velocity of both, dismount both (a passenger/vehicle swap would break), keep each
  one's own facing (yaw/pitch) unless the setting says otherwise. Fall distance is **not** reset and
  there is no fall protection: fall damage after a swap happens as usual (vanilla rules), also when a
  falling player is swapped onto the ground (the fall distance gathered before the swap counts). Apart
  from that, no damage from the swap itself, in particular no suffocation: use the same position the
  other one stood on (in their pose), and only if that is inside a solid block for this entity, put it on
  the nearest free spot; a mob that fits on no free spot nearby is not swapped with.
- **Below the world:** a damaged player whose feet are below the lowest block height of their level
  (`player.getY() < level.getMinY()`) is not swapped at all (neither with a player nor with a mob),
  whatever the damage type, so the partner is never put into the void. Checked when the hit is noted
  (so it does not use up the cooldown) and again at the swap.
- Teleports must not retrigger a swap (no recursion).

## Settings (config/damageplayerswap.json, `/dps reload`)

| key | default | meaning |
|---|---|---|
| `enabled` | true | master switch |
| `ignoredDamageTypes` | `["#damageplayerswap:ignored"]` | damage types (ids or #tags) that do NOT cause a swap. Default tag: only the void (`minecraft:out_of_world`, falling out of the world). Everything else (fire, cactus, drowning, ...) swaps; `/kill` needs no entry, the death rule covers it |
| `cooldownTicks` | 20 | min ticks between two swaps caused by the same player; 0 = no cooldown (optional) |
| `sameDimensionOnly` | false | only swap with players in the same dimension |
| `mobFallback` | true | swap with a nearby mob when no other player is eligible |
| `mobSearchRadius` | 64 | blocks |
| `safeMobSpotCheck` | false | mob fallback only picks a mob whose spot is safe for the player (see above) |
| `keepFacing` | true | each entity keeps its own yaw/pitch |
| `chatMessages` | true | tell the two players (and the mob case) what happened |
| `chatBroadcast` | false | tell every player on the server about each swap ("Swap: A ⇄ B", for a mob B is its name), whatever `chatMessages` says; each swapped player still gets exactly one line (their own with `chatMessages`, else this one). false: only the swapped players, by `chatMessages` |
| `logging` | true | log swaps |

Config is JSON, normalized on load, with a `configVersion`; bad file keeps defaults and logs loudly.
Damage type filter works like in the sister mod damageblockswap (ids and #tags, unknown ids warned about).

## Commands (permission level 2)

`/dps status` (enabled, cooldown, eligible players, mob fallback, who gets chat messages), `/dps pause`, `/dps resume` (not saved),
`/dps reload`, and for everyone nothing else. All text translatable with fallback, en_us + ru_ru.

## Client (optional, 0.2.0)

- The same jar has a client part (`src/client`, Loom split source sets), loaded only on a client. Without
  it nothing changes: servers need nothing on the clients, vanilla clients join as before.
- Settings screen drawn by Cloth Config, opened from Mod Menu's "Config" button or with a key binding
  (unbound by default). Both libraries are optional (`suggests`); without Cloth there is no screen and no
  crash (the key binding then says so in the chat), without Mod Menu only the key binding opens it. A
  Cloth build made for an older Minecraft that would crash this one when the screen closes counts as no
  Cloth (the chat names its version).
- `ignoredDamageTypes` is shown as a collapsed sub-category with one switch per common damage type
  (`DamageTypeToggles.TYPES`, localized names): on = causes a swap, off = the id is in the list. The void
  (`minecraft:out_of_world`) is a locked row, always ignored. The file format is unchanged (ids and
  `#tags`); entries without a switch (tags, modded ids, the void, malformed entries) are kept on save.
- The screen shows every config key (labels and tooltips en_us + ru_ru) and edits this game's
  `config/damageplayerswap.json`. In single player (or a LAN world this game hosts) saving applies the
  settings at once, like `/dps reload`. On someone else's server it says that the server's own config and
  `/dps` decide there; saving only changes the local file.

## Out of scope

Per-player opt-out, swapping inventories/health, changing a dedicated server's settings from a client.

## Quality bar

- Pure logic (damage filter, partner choice, cooldown, config parsing) in classes without Minecraft
  bootstrap so JUnit tests cover them.
- Gametests (src/gametest) for: chat lines (who gets which line with and without `chatBroadcast`, no
  duplicates), `/dps reload` reading `chatBroadcast`, swap of two mock players, dead player not swapped (death by a melee hit,
  by falling, by a cactus at low health), totem of undying (survived, swapped), cooldown, ignored damage
  type (only the void by default), fall damage after a swap not prevented, mob fallback with one player
  (spot not checked by default, checked with `safeMobSpotCheck`), never_swap entity type, no swap below
  the world, no recursion.
- CI matrix on Minecraft 26.1, 26.1.1, 26.1.2, 26.2, 26.3 like damageblockswap
  (`-Pminecraft_version=X -Pfabric_api_version=Y`: 26.1*: 0.155.3+26.1.2, 26.2: 0.161.0+26.2, 26.3: 0.167.0+26.3).
- Known API move: from 26.2 `Minecraft.setScreen` moved to `Minecraft.gui` (client only; bridged by name in
  `ScreenOpener`, as in damageblockswap).
- The main classes never refer to client, Mod Menu or Cloth classes (unit test), and the gametests also
  pass on a server without Mod Menu and Cloth (`runGameTest -PnoClientLibs`, in CI).
