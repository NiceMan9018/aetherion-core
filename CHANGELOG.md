# Changelog

What changes with each version of Aetherion Core and its API.

## 0.1.1-beta (31 December 2026)

Fixes for problems found in the first test version.

- Create's gears and shafts are no longer invisible under Overclocked and other packs in Aetherion's format
- With a shader pack, your hands no longer vanish for a frame next to or between portals
- No more flash of missing ground after changing the shader pack or a setting
- A portal seen through another portal shows its usual surface instead of an empty frame
- A portal surface that reappears is there in the very next frame

## 0.1.0-beta (31 December 2026)

The first public test version, for Minecraft 1.21.1 and NeoForge 21.1.

- Its own renderer for terrain, mobs and particles, in place of Sodium
- Shader packs made for OptiFine and Iris, and Overclocked in Aetherion's own format
- Mobs, chests and signs behind walls are skipped; item frames, maps and signs are drawn faster
- PBR resource packs and Distant Horizons
- Its own Video Settings, with a "Copy report" button for bug reports
- An API for mods that show other places through openings

Tested on Windows only. The known problems are in the [FAQ](FAQ.md).
