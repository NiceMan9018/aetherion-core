# Questions and known problems

## Which mods don't work with Aetherion?

**Sodium, Embeddium, Iris and Oculus.** Aetherion replaces them, and the game doesn't start with both. Addons that need one of these four don't work either.

**Entity Culling and More Culling** are not needed for the basics: Aetherion hides mobs, chests and signs behind walls itself. It doesn't do everything these two do, and we haven't tested them together with Aetherion, so please leave them out while you test.

If another mod causes trouble, please [open an issue](../../issues/new/choose) and choose "Another mod or the API".

## Which shader packs work?

| Pack | State |
|---|---|
| Overclocked | Aetherion's own pack, also on OpenGL 3.3 |
| Complementary Reimagined, Bliss, AstraLex | compared with Iris: they look the same in the scenes we checked |
| BSL, Complementary Unbound, MakeUp Ultra Fast | run; checked less closely |
| Photon | runs, but needs a newer OpenGL than 3.3, so not on a Mac |

Many others made for OptiFine or Iris should work, but not every feature is supported. If a pack looks wrong, tell us its name and version.

Overclocked is made in a format of Aetherion's own. It doesn't run in Iris or OptiFine. If something looks wrong only with Overclocked, please report it in [its own repository](https://github.com/NiceMan9018/overclocked/issues/new/choose).

## Which computers has it been tested on?

| Graphics card | System | OpenGL mode |
|---|---|---|
| NVIDIA RTX 4050 | Windows 11 | 4.5 and 3.3 |
| AMD Radeon 740M (built-in) | Windows 11 | 4.5 |
| Intel UHD 620 (built-in, a laptop from 2018) | Windows | 4.5 and 3.3 |

**Linux and macOS are untested.** macOS stops at OpenGL 4.1, so Aetherion would use its 3.3 mode there. If you try it, please tell us how it went, also if it simply works.

Aetherion picks the mode itself. If the picture is wrong, try "OpenGL Backend: GL 3.3 Core" in the Video Settings, on the Performance page.

## Is it faster than Sodium?

It depends on the scene. In the modpack All the Mods 10 it was level with or ahead of the pack's own performance mods nearly everywhere (see the table in the [README](README.md#speed)). On our Intel laptop it was about level overall: ahead under water, behind in rooms full of signs and when flying high. With Complementary it was about 30 % slower than Iris there.

## My FPS are low. What can I do?

1. Update your graphics driver.
2. Try it without a shader pack. If that is much faster, lower the pack's shadow and quality settings, or try Overclocked.
3. Lower the render distance.
4. If it is only slow near portals: every portal you see draws another world. Lower "Portal Render Scale" in the Video Settings, under Portals. That page only shows up with a mod that adds portals, such as Transitional Gateways.
5. In big modpacks, memory can run out before the graphics card does. In our tests, All the Mods 10 needed FerriteCore and ModernFix with 8 GB.

Still slow? Open an issue with your graphics card, your settings and the place where it happens.

## How do I report a problem?

1. In the Video Settings, click **Copy report** at the top right and paste it into your report with Ctrl+V. It holds your graphics card, driver, versions and Aetherion's state, but no names, worlds or servers. Nothing is sent by itself.
2. Tell us what you saw and what you did just before. A screenshot or a short video helps a lot.
3. After a crash or a freeze, add `logs/latest.log` before you start the game again, because the next start replaces it. Add the newest file in `crash-reports`, too.

Then [open an issue](../../issues/new/choose).

## My shader pack was switched off

It ran into an error. Reload it in the Video Settings or join the world again. If it happens again, please open an issue; the form tells you which files we need.

If the message says that the pack **needs a newer version of Aetherion**, update Aetherion Core. If you use Overclocked, always update both together.

## Known problems and limits

**Being worked on**

- On the Intel laptop, screen recordings sometimes show older pictures for a moment. We don't know yet whether this is visible on the screen itself, too.
- With Complementary, weak built-in graphics chips are slower than with Iris.
- Rooms with many signs were slower than with the usual performance mods on the Intel laptop. Signs are faster since then, but we haven't measured it there again.
- When you turn on a shader pack, the ground can be missing for a single frame.

**Good to know**

- **Back up your worlds.** This is an early version.
- The first start with a shader pack takes longer, because the graphics driver has to prepare it.
- AMD's driver 25.10.2 and newer is reported to hide terrain in other mods on some cards. Aetherion has a protection against it, but we have no such card to test it.
- With less than about 1.2 GB of free video memory, only the nearest of several portals to the same dimension is drawn with that dimension's own shader look. Overclocked doesn't have this limit.
- Several portals in view cost speed under a shader pack: about 1 ms per frame for each further one in our test with Complementary, in a small window.
- In the OpenGL 3.3 mode, effects that need compute shaders are missing, such as Bliss's flood-fill block lighting (off by default).
- Distant Horizons works with OptiFine and Iris packs that support it, but not with Overclocked.

## Does it do anything unusual on my computer?

One thing, only on Windows, and only in the game's own memory. Graphics drivers look at a program's command line to recognise Minecraft, and then treat it in a special way. With NVIDIA that makes the game faster, but NeoForge hides it from the driver. With newer AMD drivers it is reported to make terrain invisible.

So Aetherion changes the command line that the driver sees while the game window opens: with NVIDIA the driver recognises Minecraft, with AMD it doesn't. Right after that, the original is put back. No file, driver setting or other program is changed. You can read the code in [DriverRecognition.java](src/early/java/com/NiceMan9018/AetherionCore/early/DriverRecognition.java).

To turn it off, set `nvidiaMinecraftProfile` or `hideMinecraftFromAmdDriver` to `false` in `config/aetherion_core-client.toml` and restart the game.

Aetherion doesn't connect to the internet and doesn't send any data.

## Was this made with AI?

Yes, most of it: the code was written almost entirely by an AI assistant. A person decides what gets built and tests it on real computers. New features go through automatic checks in the running game, and we play with them. If something still doesn't work, please tell us.

## Can I put it into my modpack?

Yes. The [license](https://polyformproject.org/licenses/shield/1.0.0) allows it for Aetherion Core. The shader pack Overclocked may go in too, without asking, if you leave its files unchanged and name "Overclocked by NiceMan9018" on the modpack's page.

## Can I see the engine's source code?

Yes, it is in this repository, under [PolyForm Shield 1.0.0](LICENSE.md): you may read, change and share it, but not use it to make a competing product. For addons, please use the [API](docs/api/README.md); everything else can change at any time.
