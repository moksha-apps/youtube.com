# YouTube

An Android app with its own screens on top of https://m.youtube.com, built with [Moksha](https://github.com/nirvanacp/moksha).

Browse videos and open a player without losing the current list. The applet keeps separate browser contexts for browsing, playback and chat.

## Build and run

The Kotlin feeds require a Moksha checkout that includes `Session.observeObjects` from commit `3d0645c3`.

You need JDK 17, Android SDK 37 with `ANDROID_HOME` set to its directory, and a built Moksha checkout. Set `MOKSHA_HOME` to that checkout, or place this repository inside it.

For a new checkout, set `MOKSHA_HOME` and prepare the local packages. From the applet root run

```sh
(cd "$MOKSHA_HOME" && npm run build:local)
npm run check
npm run build
```

| Command | What it does |
| --- | --- |
| `npm run build` | Builds the Standalone app, which needs nothing else installed |
| `npm run check` | Checks `page.ts` and `moksha.json` without a full build |

The Standalone app is written to `build/outputs/apk/standalone/developer/applet-standalone-developer.apk`. Install it on the assigned emulator with `adb -s <serial> install -r <apk>`.

## Layout

| Path | What it does |
| --- | --- |
| `page.ts` | Runs inside the website and turns the page into data |
| `src/main/java/applet/` | The native screens |
| `moksha.json` | Names the website and declares the data and actions the page offers |
| `site/` | Website readers, account identity, player controls and action evidence |

[The manifest](moksha.json) separates the mobile browsing page from the lazy player and chat contexts. [The page entry](page.ts) starts [the site module](site/module.ts). Keep feed updates attached to the context that produced them.

- For an unexpected list, trace [browse](site/browse.ts) and [row parsing](site/rows.ts) before changing [the native screens](src/main/java/applet/).
- For playback, follow [watch data](site/watch.ts) and [player controls](site/player.ts). Check both the first open and switching videos.
- For account changes, check [identity](site/identity.ts) before accepting [saved items](site/saves.ts). Treat a pending website action as unresolved until [evidence](site/evidence.ts) confirms the outcome.

## Contributing

See the [product spec](SPEC.md) and [contribution guide](CONTRIBUTING.md). See [project instructions](AGENTS.md) for local conventions and [open follow-ups](TODO.md) for work that still needs verification.
