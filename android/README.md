# YouTube

An Android app with its own screens on top of https://m.youtube.com, built with [Moksha](https://github.com/nirvanacp/moksha).

## Build and run

You need JDK 17, Android SDK 37 with `ANDROID_HOME` set to its directory, and a built Moksha checkout. Set `MOKSHA_HOME` to that checkout, or place this repository inside it.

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
