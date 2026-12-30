# Contributing

Thanks for helping!

- **Bugs and ideas:** open an issue. One thing per issue, please.
- **Pull requests:** small fixes can come right away. For anything bigger, open an issue first, so no work is wasted.
- **Changes to the API** (the `api` package): open an issue first, because other mods depend on it.

## Before you open a pull request

- `./gradlew build` has to pass. It also runs the unit tests and checks that the API compiles without the engine.
- Say what you changed, why, and how you tried it in the game. For anything you can see, a picture before and after helps.
- Everything has to work with OpenGL 3.3, too. If something newer is faster, use it only where it exists.
- Only send your own work. Code from Sodium, Iris, OptiFine or a shader pack can't be accepted.

## License

By sending a change you confirm that it is your own work, and you allow NiceMan9018 to license it under the terms of the part you changed: [PolyForm Shield 1.0.0](LICENSE.md) for the mod, and [MIT](docs/api/LICENSE) for the API with its guide and example. The shader pack Overclocked has [its own repository](https://github.com/NiceMan9018/overclocked).
