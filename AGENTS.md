# YouTube

Read `mstack/START.md` from the applet's pinned guide first. If there is no pin, use the matching Moksha checkout's guide. Without either, use the [reviewed MStack guide](https://github.com/nirvanacp/mstack/blob/0741e89aeea8ad0f4dba74dba16e1a16ac786705/START.md). Follow MStack's safety and repository guidance. Open its release procedure only for a release request.

Read the relevant [spec](SPEC.md) and [tasks](TODO.md). Reconcile affected tasks when interpreting the spec, implementing features or confirming support. Follow MStack's `skills/mstack-commit/SKILL.md` for each applet commit. Keep the detailed change record in the commit body.

## Local constraints

Check the [manifest](moksha.json), [build steps](README.md) and [local checks](CONTRIBUTING.md). Use only the default Dev build for development. Never sign or publish a release. Keep private data out of Git.

Use a phone only on explicit request. Follow MStack's device safety rules. Reuse approval for routine in-place Dev updates on the same phone and package only for the agreed scope of this thread. Ask separately for removal, a different target or any risk to data or sessions.

Keep browser logic in `site/` and Kotlin screens in `src/main/java/applet/`. Route browse, playback and chat events only to their originating context.

This app already has a signing identity. Never use `--first`.
