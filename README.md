![Aetherion Core](art/aetherion-banner.gif)

# Aetherion Core

A rendering engine for Minecraft 1.21.1 on NeoForge. It replaces Sodium and Iris: fast terrain, shader packs, and views into other dimensions that you can see through and walk through.

![The Overclocked shader pack at sunset, in both of its modes](docs/images/overclocked.jpg)
*Aetherion's own shader pack, Overclocked: Similarities on the left, Horizons on the right.*

> **Early test version.** Back up your worlds. Get it from the [releases page](../../releases). Most of the code was written with an AI assistant ([more about that](FAQ.md#was-this-made-with-ai)). So far it has been tested on three graphics chips (NVIDIA, AMD and Intel), all on Windows. Linux and macOS are untested.

## What it does

- **Terrain, mobs and particles** are drawn by its own renderer, which leaves out what you can't see.
- **Many shader packs** made for OptiFine and Iris work, but not all of them, and Iris supports more. Compared with Iris so far: Complementary Reimagined, Bliss and AstraLex.
- **[Overclocked](https://github.com/NiceMan9018/overclocked)** is our own shader pack, in a format made for Aetherion. It is a separate download. In our tests at 1080p it ran about three times as fast as Complementary.
- **Other worlds** can be drawn at the same time as yours, with their own light, weather, mobs and particles. Our second mod, [Transitional Gateways](https://github.com/NiceMan9018/transitional-gateways), uses this for its portals. It is a separate download.
- **PBR resource packs** and **Distant Horizons** are supported.
- **Its own Video Settings screen.** Hold Shift while opening it to get Minecraft's own.

## Speed

Average FPS in the modpack All the Mods 10 at 1080p. "Original" is the pack with its own performance mods, such as Sodium and Iris. Two runs each on 29 December 2026.

| Scene | No shaders: Aetherion | No shaders: Original | Complementary: Aetherion | Complementary: Original |
|---|---|---|---|---|
| Standing still | 168 | 167 | 135 | 129 |
| Fast flight | 124 | 134 | 102 | 105 |
| About 2,000 chests | 71 | 67 | 67 | 42 |
| 300 mobs | 67 | 67 | 44 | 29 |
| Modded blocks | 108 | 81 | 82 | 43 |
| Constant block changes | 129 | 100 | 96 | 56 |
| Everything at once | 77 | 71 | 60 | 41 |

Two runs of the same build can differ by 5 to 10 %.

## What you need

- Minecraft 1.21.1 with NeoForge 21.1
- A graphics card with OpenGL 3.3 or newer. Some shader packs need more, but Overclocked doesn't.
- **No Sodium, Embeddium, Iris or Oculus.** Aetherion replaces them and doesn't start next to them.

## Install

1. Download `aetherion_core-0.1.1-beta.jar` from the [releases page](../../releases) and put it into the `mods` folder.
2. If you like, download `Overclocked.zip` from [its releases](https://github.com/NiceMan9018/overclocked/releases) and put it into the `shaderpacks` folder, still zipped.
3. Pick a shader pack in the game under Options > Video Settings > Shaders.

## Build it yourself

You need Java 21. The jar ends up in `build/libs`.

```
./gradlew assemble
```

To start the game straight from the project, run `./gradlew runClient`. To have Overclocked in there and in the tests, clone [its repository](https://github.com/NiceMan9018/overclocked) into `packs/Overclocked` first.

## Something wrong, or an idea?

Look at the [questions and known problems](FAQ.md) first. If that doesn't help, [open an issue](../../issues/new/choose). For a crash or a bug we need the crash report, the log, your versions and which mods are involved; the form tells you where to find them.

What is new in each version is in the [changelog](CHANGELOG.md). Pull requests are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md).

## Build your own mod on it

Other mods can use Aetherion through its API: say where an opening is and which place is seen there, and Aetherion draws it. The [API guide](docs/api/README.md) has everything you need, with an example. `./gradlew apiKit` puts the API jar and the guide into `build/api-kit`.

## License

[PolyForm Shield 1.0.0](LICENSE.md). You may use, change and share Aetherion Core, but not to make a product that competes with it. The API for other mods (`docs/api` and the `api` package) is under the [MIT license](docs/api/LICENSE).

The shader pack **[Overclocked](https://github.com/NiceMan9018/overclocked)** has its own repository and license: All Rights Reserved. You may play with it and include it unchanged in a modpack that credits it, but not share it in other ways or publish changed versions.

Aetherion Core is not an official Minecraft product, and it isn't connected to Mojang, Sodium, Iris or Complementary.
