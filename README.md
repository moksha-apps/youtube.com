# YouTube for Moksha

Find a moment in a long video, preview it and share a link that starts there. This independent Android applet uses [Moksha](https://github.com/nirvanacp/moksha) to play videos from [YouTube](https://m.youtube.com/).

<p>
  <a href="docs/screenshots/welcome.png"><img src="docs/screenshots/welcome.png" width="230" alt="Welcome screen with Sign in with Google, Watch without an account and a settings button"></a>
  <a href="docs/screenshots/feed.png"><img src="docs/screenshots/feed.png" width="230" alt="Search results for Field recording filtered to Channels, with channel names and subscriber counts"></a>
  <a href="docs/screenshots/share.png"><img src="docs/screenshots/share.png" width="230" alt="Share video with a 30-second passage named Reedbed at first light, starting at 1:24 and ending at 1:54"></a>
</p>

*Android Layoutlib rendered these applet screens in the Moksha theme with sample data. Tap an image to see it full size.*

## Find a recording

On your first visit, choose **Watch without an account** or **Sign in with Google**. Search for `field recording` and choose **Channels** to request channel results. Open a channel and use **Search this channel** to look for a subject such as birdsong.

Choose **Add to queue** in a video menu and tap **View** to reorder videos before starting one. Reopen the queue from a video menu if the message disappears.

While watching, open the description and choose **Show transcript** if the video offers one. Tap a line to jump to that point. Drag the transcript to read ahead. Tap **Follow** to resume. To line up another recording, open its menu and choose **Play next**. Tap **Your queue** under the player to change the order.

## Share a passage

1. Open a recorded video at least two minutes long. Once the player shows its length, tap **Share** and turn on **Name a passage**.
2. Enter `1:24` as the start time, give the passage a name and enter a length of 1 to 60 seconds that fits before the video ends. Try 30 seconds and tap **Preview here**. The silent preview uses the video clock to pause at `1:54`. An ad or a switch to another video cancels the preview.
3. Reopen **Share** on the same video, turn on **Name a passage**, choose **Last preview** and tap **Share passage**. Choose where to send it in the Android share sheet.

The message includes the name, time range and a link to the original video. The link starts at `1:24` and playback continues past `1:54`. The applet keeps the last preview in memory for the current video.

Sharing a passage doesn't publish a public clip. To create one, sign in and choose **Open video on YouTube**. If you see **Clip**, enter the name and times there.

## Choose how to watch

Open **You**, then **Settings**. Under **Appearance**, switch between the default Moksha theme, Classic Light and Classic Dark. Under **Time management**, set a break reminder or a daily Shorts limit. Under **Playback**, turn off **Show Shorts** to hide the Shorts tab and shelves. Turn on **Ambient colour behind the player** for a soft tint from a thumbnail the applet already has.

Autoplay starts on. Turn it off in Playback to stop suggested videos playing automatically. Muted feed previews start off for new profiles. The browser must confirm that it can mute the page. If it cannot, the applet can refuse to open YouTube. Retry checks the page and account. Press Play again if playback paused or the previous start was interrupted.

To watch on a TV, tap **Cast** and choose **Open the YouTube app**. This pauses local playback and opens YouTube Home. Check your account, then choose the TV and video there. For devices on different networks, expand **Link with TV code** in the sheet.

## Accounts and local data

When **Who is watching?** appears, choose a profile or guest access. If the saved list is damaged, some accounts can stay closed and a choice may last for this session only. If a switch fails to save, the applet warns you that the choice is temporary. Check which account opens after a restart.

If the applet reports a failed account-list change, free space and use **Force stop** in Android settings before reopening. **Go back to the last saved settings** can lose the newest change. The applet can preserve up to three damaged copies per file. Removal can erase damaged copies of shared lists. **Finish removing** retries all eligible pending removals, including that shared cleanup. Older channel data and browser sign-ins can remain. Clearing app storage would remove every local profile and session.

The applet saves encrypted drafts locally, including one post draft and separate video and Short details. Continuing to YouTube can copy text to the Android clipboard. Check the account in Studio or Google because those pages open separately. Rate a video, subscribe or save to Watch later here when YouTube identifies the action. You can post a comment or reply when the site provides a matching form and a channel is ready. Tap Subscribed and confirm the channel name to unsubscribe. Use Save to playlist to check Watch later and inspect your other lists. Unsupported choices, channel creation and new playlists use the original page. Searches and playback can still affect YouTube history. See the [product guide](SPEC.md) for recovery and privacy details.

## For developers

The applet keeps separate browser contexts for browsing, playback and chat. The player opens over the current list so you can return to your place.

### Build and run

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

### Layout

| Path | What it does |
| --- | --- |
| `page.ts` | Runs inside the website and turns the page into data |
| `src/main/java/applet/` | The native screens |
| `moksha.json` | Names the website and declares the data and actions the page offers |
| `site/` | Website readers, account identity, player controls and action evidence |

[The manifest](moksha.json) separates the mobile browsing page from the lazy player and chat contexts. [The page entry](page.ts) starts [the site module](site/module.ts). Keep feed updates attached to the context that produced them.

- For an unexpected list, trace [browse](site/browse.ts) and [row parsing](site/rows.ts) before changing [the native screens](src/main/java/applet/).
- For playback, follow [watch data](site/watch.ts) and [player controls](site/player.ts). Check both the first open and switching videos.
- For account changes, follow [identity](site/identity.ts), the [native action list](src/main/java/applet/Actions.kt) and the [website rules](site/commands.ts). The page checks the account, target and current state before the press. Only the matching reply or a fresh read can confirm a change. A page visit alone supplies no [evidence](site/evidence.ts) of success.

### Contributing

See the [product spec](SPEC.md) and [contribution guide](CONTRIBUTING.md). See [project instructions](AGENTS.md) for local conventions and [open follow-ups](TODO.md) for work that still needs verification.

### Font licenses

The applet bundles [Zen Maru Gothic](src/main/assets/licenses/zenmarugothic-OFL.txt) and [IBM Plex Mono](src/main/assets/licenses/ibmplexmono-OFL.txt) under the SIL Open Font License. The links open the original notices.
