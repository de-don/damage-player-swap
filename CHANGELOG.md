# Changelog

## Unreleased
- Project scaffold.
- Core: taking damage swaps the player with a random other player (same tick, dimension included),
  no swap on a lethal hit, per-player cooldown, ignored damage types (ids and #tags, default tag
  `damageplayerswap:ignored`), `sameDimensionOnly`, `keepFacing`, fall distance and velocity reset,
  dismount, safe spot when the target is inside blocks, no recursive swaps.
- Config file `config/damageplayerswap.json` with `configVersion`, normalized on load; a broken file
  keeps the defaults and is reported loudly in the log.
