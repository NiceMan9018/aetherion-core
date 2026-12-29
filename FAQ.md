# Questions and known limits

## Which mods don't work with Aetherion?

**Sodium, Embeddium, Iris and Oculus.** Aetherion replaces them, and the game doesn't start with both. Addons that need one of these four don't work either.

If another mod causes trouble, please [open an issue](../../issues/new/choose) and choose "Another mod or the API".

## Which shader packs work?

Overclocked, Complementary Reimagined, Bliss and AstraLex are tested. Many others made for OptiFine or Iris should work, but not every feature is supported. If a pack looks wrong, tell us its name and version.

## My FPS are low. What can I do?

1. Update your graphics driver.
2. Try it without a shader pack. If that is much faster, lower the pack's shadow and quality settings, or try Overclocked.
3. Lower the render distance.
4. If it is only slow near portals: every portal you see draws another world. Lower "Portal Render Scale" in the Video Settings, under Portals.
5. In big modpacks, memory can run out before the graphics card does. In our tests, All the Mods 10 needed FerriteCore and ModernFix with 8 GB.

Still slow? Open an issue with your graphics card, your settings and the place where it happens.

## My shader pack was switched off

It ran into an error. Reload it in the Video Settings or join the world again. If it happens again, please open an issue; the form tells you which files we need.

## Known limits

- Aetherion has only been tested on one Windows 11 laptop with an NVIDIA RTX 4050. AMD, Intel, Linux and macOS are untested.
- With less than about 1.2 GB of free video memory, only the nearest of several portals to the same dimension is drawn with that dimension's own shader look. Overclocked doesn't have this limit.
- Several portals in view cost speed under a shader pack: about 1 ms per frame for each further one in our test with Complementary, in a small window.

## Can I put it into my modpack?

Yes. The [license](https://polyformproject.org/licenses/shield/1.0.0) allows it for Aetherion Core. The shader pack Overclocked may go in too, without asking, if you leave its files unchanged and name "Overclocked by NiceMan9018" on the modpack's page.

## Can I see the engine's source code?

Yes, it is in this repository, under [PolyForm Shield 1.0.0](LICENSE.md): you may read, change and share it, but not use it to make a competing product. For addons, please use the [API](docs/api/README.md); everything else can change at any time.
