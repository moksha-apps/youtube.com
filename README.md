# YouTube

An Android app with its own screens on top of https://m.youtube.com, built with [Moksha](https://github.com/nirvanacp/moksha).

Browse videos and open a player without losing the current list. The applet keeps separate browser contexts for browsing, playback and chat. See [how the applet works](.specs/current.md).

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
| `npm run build:lite` | Builds the Lite app, which uses the Moksha app on the same device |
| `npm run check` | Checks `page.ts` and `moksha.json` without a full build |

The Standalone app is written to `build/outputs/apk/standalone/developer/applet-standalone-developer.apk`. Install it on a chosen device with `adb -s <serial> install -r <apk>`.

## Layout

| Path | What it does |
| --- | --- |
| `page.ts` | Runs inside the website and turns the page into data |
| `src/main/java/applet/` | The native screens |
| `moksha.json` | Names the website and declares the data and actions the page offers |
| `.specs/current.md` | Decisions for this app |

## Contributing

Start with [the contribution guide](CONTRIBUTING.md). See [project instructions](AGENTS.md) for local conventions and [open follow-ups](TODO.md) for work that still needs verification.
