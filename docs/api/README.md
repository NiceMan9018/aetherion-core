# Aetherion Core API

Aetherion Core is a rendering engine for Minecraft 1.21.1 on NeoForge. With this API your mod can use it to show another dimension, or a far part of the same one, inside the player's world: portals, windows, cameras, mirrors of a place.

You say **where** the opening is, **which place** is seen through it, and **what is there**. Aetherion does the rest: drawing, light, weather, particles, shader packs and culling.

The API is all you need. Please use nothing outside the `api` package: the engine behind it can change at any time.

## Set up

Put `aetherion_core-1.0-SNAPSHOT-api.jar` into your project's `libs` folder, and in `build.gradle`:

```groovy
dependencies {
    compileOnly files('libs/aetherion_core-1.0-SNAPSHOT-api.jar')
}
```

The API jar is only for compiling. To play, you need the real Aetherion Core in the `mods` folder. In your `neoforge.mods.toml`:

```toml
[[dependencies.your_mod]]
modId = "aetherion_core"
type = "required"
versionRange = "[1.0-SNAPSHOT,)"
ordering = "AFTER"
side = "CLIENT"
```

Aetherion only runs on the client. A dedicated server doesn't need it, so don't touch the API in code that runs there.

## The parts

| Part | What it is |
|---|---|
| `AetherionApi` | The way in: `viewports()`, `hideBlocks(...)`, `isLeftOut(...)` |
| `PortalShape` | Where the opening is, how big, and which way it faces |
| `PortalTransform` | Which place is seen: moves and turns positions from here to there |
| `ViewportDescriptor` | All of that together, with the dimension, view distance and picture scale |
| `ViewportHandle` | Your open view: move it, ask whether it's ready, let it open from the middle, give it a colour, walk through it, close it |
| `SecondaryLevelFeed` | You write this: it delivers what is in the other world |
| `SecondaryLevelSink` | Where your feed puts chunks, block changes, light, time, weather and mobs |
| `SecondaryLevelEvent` | Tells you when another world, or a chunk in it, is loaded or unloaded |

## A first window

![A window in the Overworld that shows the purple sky of the End](example-window.jpg)

[ExampleWindow.java](ExampleWindow.java) opens this window, which shows the End's sky (here with the Overclocked shader pack). The heart of it:

```java
PortalShape shape = new PortalShape.Rect(middle, new Vec3(0, 0, 1), new Vec3(0, 1, 0), 2.0, 3.0);
PortalTransform transform = PortalTransform.translation(middle, new Vec3(0.5, 80.0, 0.5));
ViewportDescriptor descriptor = new ViewportDescriptor(Level.END, shape, transform, 8, 1.0F, Set.of());
SecondaryLevelFeed feed = SecondaryLevelFeed.empty(SecondaryLevelSpec.sameWorldAsPlayer(BuiltinDimensionTypes.END));
ViewportHandle window = AetherionApi.viewports().register(descriptor, feed);
```

Close the handle when you no longer need it. With no view open, the system costs nothing.

## Filling the world

A client only knows the dimension its player is in. To show more than sky, your mod has to send the rest from the server:

1. On the server, collect the chunks around the place that is seen, and send them with your own payloads.
2. On the client, write a `SecondaryLevelFeed`. Aetherion calls `attach(sink)` when the view opens.
3. Pass what arrives on to the sink. It takes Minecraft's own packet data, and you can call it from any thread.

| To show | Call |
|---|---|
| Chunks with their light | `acceptChunk`, `unloadChunk`, `updateLight` |
| Block changes | `updateBlock`, `updateBlockEntity` |
| Time and weather | `updateWorldState` |
| Mobs, items and effects | `acceptEntityPacket`, with `Flag.ENTITIES` in the descriptor |

## Walking through

- **Into another dimension:** return `true` from `promotable()` in your feed. When the server then moves the player there, the world you already show becomes their own, without a loading screen.
- **Within one dimension:** call `enter()` on the handle at the moment they cross.
- **The view back:** open one as usual. If `resumed()` is true, it still has the chunks the player just left, and you only need to send what's missing.

Only allow this when your feed delivers exactly what the server would send.

## Rules

- Call everything on the render thread, except the sink.
- Turning is fine, but scaling isn't: the transform may only move and rotate.
- Places far apart need a feed each, even in the same dimension.
- Your view replaces a portal block? Leave that block out of the picture with `hideBlocks`.
- You draw outlines or similar in the world yourself? Skip them where `isLeftOut` is true.

## A complete example

[Transitional Gateways](https://github.com/NiceMan9018/transitional-gateways) builds its see-through portals on this API.

## License

The API, this guide and the example are under the [MIT license](LICENSE), so you can use them in any mod. Aetherion Core itself has its own license, [PolyForm Shield 1.0.0](https://polyformproject.org/licenses/shield/1.0.0): you may play with it and build on it, but not use it to make a competing product.
