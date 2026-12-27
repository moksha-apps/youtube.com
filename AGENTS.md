# YouTube for Android

## Feature tracking

Read [SPEC.md](SPEC.md) for the intended experience and [TODO.md](TODO.md) for the work list. Check current behavior and project constraints separately. A target feature alone grants no permission to change code or perform a site action.

Whenever you implement a feature, discover existing support or reason through the spec, reconcile the affected tasks with the thread's decisions. Add missing items, split partial work, revise changed requirements and remove duplicates or superseded tasks. Preserve unrelated verification notes. If the task must stay read-only, report the proposed changes instead.

Use status marks only in TODO.md. Mark a verified feature or completed note with ✅ and check its box. Leave ordinary open or unassessed work unchecked without a mark. For incomplete work use ❌ for a direct conflict with the applet's goals or ⚠️ for a partial or uncertain conflict. Give the reason and what would settle it. Revisit marks when decisions or evidence change. Keep the spec free of status marks.

For applet design, follow the selected MStack guide. For new applets or requested theme changes, open skills/mstack-theme/SKILL.md in that guide. For redesigns use workflows/redesign.md. Preserve existing themes for local UI fixes.

Read [current behavior](.specs/current.md) and [the manifest](moksha.json). Keep project decisions in `.specs/`.

## Working agreements

- Start with [README](README.md) and [Contributing](CONTRIBUTING.md). Follow the pinned MStack guide when available, otherwise use the matching Moksha checkout’s `mstack/START.md`. Keep site decisions here.
- Keep browser logic in `site/` and Kotlin screens in `src/main/java/applet/`. Distinguish browsing, playback and chat when routing events.
- Leave `main` untouched. Normally start a short task branch from `origin/develop` in a separate Git worktree and open a PR into `develop`. Work directly on `develop` only for a small change the maintainer explicitly requests there. Ask before publishing unless the request already covers it. Never force-push.
- Run the smallest relevant check and report what you could not verify. Keep credentials, session data and personal content out of Git. Use synthetic data for writes.
- Add concrete follow-ups to [TODO.md](TODO.md) with enough context to resume and a clear way to tell when each is done. Update existing entries before adding duplicates.

## Independent checkout

Run Git commands from this repository's root. Verify the remote, branch, commit and working tree before editing. Fetch `origin` before publishing and inspect the full outgoing range. Stop on divergence or a rejected push. Confirm the remote SHA after pushing. Leave merges to the maintainer.

Export `MOKSHA_HOME` as the absolute path of a separate [Moksha checkout](https://github.com/nirvanacp/moksha) matching the intended SDK. Use JDK 17 and set `ANDROID_HOME` to the SDK with Android API 37. In the platform root run `npm run setup` on first use and `npm run build:local` after setup or SDK changes. Record the platform commit used. Initialize its MStack guide with `git submodule update --init -- mstack` if missing.

Back at the applet root run `npm run check` and `npm run build`. Check the manifest and page module before exercising the affected journey.

Use the default Dev APK on an assigned emulator. Select the serial explicitly and pass `--application computer.nirvana.moksha.dev` to applet device commands. Never rely on the default device or run scripts that use untargeted adb commands. Require an explicit request for production operations and separate approval for each phone install, upgrade or removal. Stop on a signer mismatch. Never uninstall or clear data to fix an upgrade without informed approval.

## Version selection

Ask the developer for the exact `versionName` and `versionCode` in `build.gradle.kts`. Compare with remote tags and prior signed builds. Require a fresh release name and a code above every distributed code for this package. Preserve the applet ID and production package. Change SDK pins and manifest or protocol revisions only with explicit values and a compatibility check. Match the app version in `package.json` and the root package metadata in `package-lock.json`.

## Private Standalone release

1. Use clean, reviewed commits. Set `APPLET` to this repository's absolute root and `MOKSHA_REFERENCE_APK` to a trusted signed production Moksha APK for Lite verification. Export both. From a matching [Moksha checkout](https://github.com/nirvanacp/moksha) with the release tool, run `npm run release:applet -- help` and `npm run release:applet -- check "$APPLET"`. This unsigned check covers both variants. Never install its outputs.
2. Resolve failures before signing. Agents may run only the release tool’s help and check modes. Report the verified revisions. The developer runs `npm run release:applet -- sign "$APPLET"` personally in macOS Terminal from the same platform root with the same environment. The developer reviews the inputs and types `SIGN`. This app already has a signing identity. Never use `--first`. If enrollment is missing, the developer restores the existing key and runs `npm run release:applet -- setup "$APPLET" "$TRUSTED_APK"` with a trusted previous signed Standalone APK.
3. Only the developer handles signing, credentials, Keychain, encrypted backups and publication. Keep passwords separate from backups. Ask only for the completed archive directory. Verify `SHA256SUMS` and compare the archive revisions, version and code with the reviewed build. Compare the package ID and signer with the prior APK. Keep APKs private. Signing grants no installation or upload permission. Open a release PR from `develop` to `main` only on request.

## After the release merge

1. Run `git fetch origin main` and identify the actual release merge, even if the branch has advanced. Confirm the merge belongs to that history and its Git tree matches the applet revision recorded in the signed archive. Stop on any mismatch.
2. Check `git ls-remote --tags origin` for `v<versionName>` in this repository. Use the released app version. If missing, give the developer the exact annotated tag and single-tag push commands with the verified full merge SHA. Only the developer creates or pushes tags. Never move, delete or reuse a published tag.
3. Verify the remote tag resolves to that SHA. For an annotated tag read the line ending in `^{}`. Report the version, code, merge SHA, tag target and any missing checks. Keep the release open if the tag is missing or points elsewhere. A merge or local tag alone is insufficient.
