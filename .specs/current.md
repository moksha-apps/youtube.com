# YouTube source map

[The manifest](../moksha.json) separates the mobile browsing page from the lazy player and chat contexts. [The page entry](../page.ts) starts [the site module](../site/module.ts). Keep feed updates attached to the context that produced them.

- For an unexpected list, trace [browse](../site/browse.ts) and [row parsing](../site/rows.ts) before changing [the native screens](../src/main/java/applet/).
- For playback, follow [watch data](../site/watch.ts) and [player controls](../site/player.ts). Check both the first open and switching videos.
- For account changes, check [identity](../site/identity.ts) before accepting [saved items](../site/saves.ts). Treat a pending website action as unresolved until [evidence](../site/evidence.ts) confirms the outcome.

See the [contribution guide](../CONTRIBUTING.md) for a manual check and [TODO](../TODO.md) for outstanding verification.
