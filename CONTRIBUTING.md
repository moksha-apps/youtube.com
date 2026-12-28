# Contributing to YouTube

Keep browser logic in `site/` and Kotlin screens in `src/main/java/applet/`. Distinguish browsing, playback and chat when routing events.

## Start a change

Run these commands from the repository root. Replace the example branch and folder with names for your task. A worktree keeps your current checkout and its uncommitted work in place.

```sh
git fetch origin
git worktree add -b docs/local-setup ../youtube.com-local-setup origin/develop
cd ../youtube.com-local-setup
```

Use a short lowercase name such as `feat/search`, `fix/restore-scroll` or `docs/local-setup`. In a paired Moksha workspace, put this worktree in the corresponding applet directory of the other checkout instead. Never copy a working tree or link one checkout into another.

## Check your change

Set `MOKSHA_HOME` and `ANDROID_HOME` as described in the [README](README.md). Run `npm run check` from this directory. For app changes run `npm run build` and use the default Dev APK on an assigned emulator. Open a video, go Back and start another video. Check the title, playback and return position. On an account switch, confirm that saved lists from the previous account disappear.

For a docs change, check the links and commands you touched. Review `git diff --check` and stage only your own paths. Keep private data, local paths, credentials and generated build outputs out of commits.

## Share the result

Follow the [applet commit guidance](AGENTS.md) for each focused change. Explain the previous behavior, the reason for the change and how it works now in the commit body. When sharing a task branch, open a pull request against `develop`. Describe what changed, how to reproduce it and what you verified. Put deferred work in [TODO.md](TODO.md) with an observable completion condition.

Leave `main` to the maintainers. A direct change on `develop` needs a specific maintainer request and a clean, current checkout. If a push is refused, stop and report it. Never force-push.
