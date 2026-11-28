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
- Config file `config/damageplayerswap.json` with `configVersion`, normalized on load; a broken file
  keeps the defaults and is reported loudly in the log.
