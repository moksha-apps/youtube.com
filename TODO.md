# YouTube tasks

The numbered sections follow the [product specification](SPEC.md). Each describes what the source implements and where the viewer continues on another screen or website. Checkmarks apply only to the cases described. Open items beginning with "On Android" need a device. The [host checks](#host-checks) use synthetic data or inspect the Dev APK.

## 1. Accounts and private viewing

On the first visit, Welcome shows an arch illustration above Google sign-in and guest viewing. The settings shortcut opens Moksha Settings before the first browser session. A saved choice, previous guest history or an existing account skips Welcome. The applet keeps separate profiles, supports local account ordering and removal, and offers an isolated Incognito profile. Google handles sign-in and security checks. **Switch channel** opens YouTube's You page. The viewer then opens the account menu.

- [ ] On Android, try both first choices on fresh profiles. Reopen each, upgrade a returning guest and check that a failed page offers retry, guest access and Settings.
- [ ] On Android, add and reorder two test accounts, restart, switch to a brand channel and reconnect after expiry. Check that previous lists and drafts disappear. Check cancellation and confirmed local removal with disposable profiles.
- [ ] On Android, enter Incognito, search and play, then leave or restart. Check the indicator, profile cleanup, restored searches and absence of private activity in account history.
- [ ] Add per-account controls for link handling and alerts.

## 2. Home and recommendations

Home draws video details, channel links, Shorts shelves, live and upcoming items, posts and poll choices. YouTube supplies the topic chips. An eligible centered card can show an animated thumbnail after one second. The menu offers queue actions, sharing and site-supplied actions. Undo cancels pending "Not interested" feedback before sending. Poll voting, discussion and video reporting open YouTube. Signed-in feeds leave space below the last row for Create. On a main feed, Create moves to the top bar while the mini player is open.

- [ ] On Android, try pull to refresh, topic, live and recent chips when offered, separate channel and video taps, the mini player and Back. Check that the last row menu clears Create and that Create stays reachable with the mini player open. Check empty guest Home and retry.
- [ ] On Android 9 or later, check preview start and stop on scroll, menu, playback, tab and foreground changes. Try missing thumbnails, Incognito, metered Wi-Fi, Data saver and Reduce motion.
- [ ] On Android, open a shelf poll and check one discussion link, image options and return. Check that Incognito hides the link.
- [ ] On Android, use test data to check Watch later, Undo within five seconds, leaving before dispatch, confirmation for channel feedback and recovery from a refused change.
- [ ] Provide a way to reverse sent recommendation changes where YouTube offers one.

## 3. Subscriptions

The feed starts in YouTube order. The channel strip includes named creators with a channel path in loaded rows and shelves. Last 24 hours uses explicit publication times or estimates from recognized age labels in the page language. A previous calendar date alone cannot establish whether an upload falls inside the window. Filters include Last 24 hours, Videos, Shorts, Live, Posts and Continue watching. Choose **All your channels** for a searchable list. Open a channel for subscription controls and YouTube alert options.

- [ ] On Android, sign in and check channel filtering, paging, empty results and the complete channel list. Verify newest-first ordering and the unsubscribe confirmation.
- [ ] On Android, compare the filter against live localized labels. Leave it open across the cutoff and resume after backgrounding. Select a creator found only inside a shelf and check paging and reset.
- [ ] Add per-channel alert controls to the subscription list when supported.

## 4. Watching

The player supports drag to minimize, full screen, seeking, previous and next, a configurable double tap and hold speed. Playback settings include quality, speed, captions, audio tracks when available, loop, sleep timer and control timeout. The watch page offers ratings, subscription, Share, Queue and Save. It shows description text, views, dates, chapters and transcript cues when supplied. Suggestions can show only the current channel.

- [ ] On Android, check rotation, manual full screen, scrubbing, drag, mini player, Back, control timeout and picture in picture. Match jump feedback to the selected interval and restore the prior speed on release.
- [ ] On Android, check rating and subscription changes on fixtures. Check quality on Wi-Fi and mobile data, Data saver, speed, captions, size, contrast, audio track changes, loop and timer expiry across videos.
- [ ] On Android, follow a transcript, turn following off, seek by cue or chapter, retry an unavailable transcript and follow description links and hashtags. Check the return position and both suggestion filters.
- [ ] Fill in missing exact counts, music credits and additional relevance filters when the page supplies them.
- [ ] Add available stable volume, voice boost and annotation controls. Check background eligibility separately from picture in picture.
- [ ] Add eligible download and report controls beside the player. Video menus currently open YouTube for reporting.

## 5. Saving and distribution

The **Save** sheet shows playlist membership. Creating a playlist opens YouTube. The applet shares videos, channels, eligible playlists and single-source sounds. On a recorded video with known duration, Share accepts a fixed start and an optional named passage of 1 to 60 seconds. The sheet shows a name counter, the selected range and the available length. The player pauses when its media clock reaches the selected end. An ad or player change cancels the preview. The applet retains the last preview in memory for that video.

**Share passage** sends the name, range and a start link to Android. Playback through the link continues beyond the selected end. The viewer chooses the recipient. Publishing a public clip requires re-entering details on YouTube where available.

- [ ] On Android, save to multiple test playlists, inspect fixed entries and open playlist creation. Verify recovery from rejected or interrupted saves without a duplicate change.
- [ ] On Android, share from the beginning, current time and typed time. Try an unknown duration, a live stream, a missing chooser and a change of video with Share open.
- [ ] On Android, preview at different speeds, interrupt with buffering, an ad or a seek, then reload Last preview. Check the outgoing message and continued playback. Check the manual Clip entry separately.
- [ ] On Android, check channel, playlist, comment and sound links. Check private playlists, ambiguous sound sources and report destinations for each target.
- [ ] Add supported non-video report routes for posts and channels. Keep publication and private recipient selection explicit.

## 6. Playback order and TV

The queue shows the current video, remaining time and upcoming entries. It supports drag handles, move buttons, removal, shuffle, repeat and confirmed clearing. The five-second transition offers Stay here and Play now. A nonempty queue can advance with autoplay off.

- [ ] On Android, check duplicate entries, previous and next, shuffle, repeat, removal, cancelled drags, accessible move buttons and both outcomes of Clear.
- [ ] On Android, cancel or accept the countdown with autoplay on and off, including a manual queue. Open the same video in two playlists and check which list continues.
- [ ] Add TV discovery, selection, active destination, remote controls and disconnection.

## 7. Live and scheduled viewing

Live playback has a Go to live control. The chat panel embeds YouTube chat for the current stream. An upcoming video with a start time can show a countdown and open a local calendar editor. The viewer saves the event and chooses reminders there. A missed start stays separate from a confirmed end. **Refresh status** checks the same video's metadata without restarting playback. An elapsed broadcast end time can confirm that the stream ended.

- [ ] On Android, seek behind live, return to the live edge, open chat, change streams and check closure. Verify which chat modes and composition controls YouTube offers.
- [ ] On Android, check local time, countdown expiry, missing calendar, cancellation and hidden calendar actions in Incognito. Verify YouTube alerts independently.
- [ ] On Android, compare a delayed start with a completed stream. Refresh the status, interrupt the connection and change videos. Check that ads and playback continue undisturbed and that a replay can still play.
- [ ] Complete site-supported chat participation, paid chat handoff and YouTube live or premiere reminders. Keep paid steps on YouTube.

## 8. Comments and replies

Comments and replies open alongside playback. The applet shows available sort choices, pins, verified author badges, channel owner highlights and creator hearts. Reply lists use video and parent IDs. Encrypted drafts belong to a profile, video and optional parent. After **Copy draft and open YouTube**, the viewer pastes, reviews and submits the text on the site. Highlighted links lead to YouTube for ratings, reports and author actions.

- [ ] On Android, compare closed, empty and unavailable discussions. Check top, newest and video-time sorts where offered, the website fallback, nested replies and late results after changing videos.
- [ ] On Android, edit, dismiss and recover drafts after restart, change profiles and confirm discard. Check that YouTube opens the intended thread and the draft survives an interrupted post.
- [ ] On Android, share a reply, open Comment history, and check rating, reporting, edit and delete availability on a disposable thread. Check that moderation alone never marks a comment as yours.
- [ ] On Android, compare comments and replies by verified authors with those by an unverified channel owner. Check which badges YouTube supplies and how TalkBack announces them. Try long author names and large type.
- [ ] Add native submission only with reliable confirmation and recovery after an uncertain result.

## 9. Shorts

Shorts supports swiping, tap to pause, hold speed, reactions, comments, subscription, saving and sharing. Its menu includes description, speed, available captions and sound actions. Sound reuse, remix and reporting depend on YouTube.

- [ ] On Android, check swipes, previous and next accessibility actions, pause, hold and ad transitions. Verify the description, actions, sound and replies follow the current Short.
- [ ] On Android, open the sound page, inspect reuse and remix availability and return. Check the daily limit on re-entry, after restart and the next day.
- [ ] Add supported recommendation feedback and explicit full-screen controls for Shorts. Check how to handle unavailable remix or report options.

## 10. Channels

When the channel header scrolls out of view, the top bar shows a compact identity. Tap it to return to the header. A missing channel page offers **Try again** and **Search YouTube**. YouTube supplies the available tabs. The applet offers channel search, share and subscription controls. **Channel options** opens YouTube for alerts and membership. Post links open the discussion there.

- [ ] On Android, check the header and tabs for Home, videos, Shorts, live, podcasts, playlists and posts. Search within one channel and return to the same tab.
- [ ] On Android, check unsubscribe confirmation, alert and membership entry points and post discussion. Verify the selected channel after returning.
- [x] ✅ On Samsung at `3d866e9`, a guest opened a channel from search results. Scrolling past the header showed the channel title and handle in the top bar. Tapping them restored the full header.
- [ ] On Android, repeat the header check with large text and Reduce motion. Compare an empty tab, a missing page and a connection failure. Check retry, search and Back.
- [ ] Provide a supported way to hide a channel from comments.

## 11. Search and history

Search accepts typing, suggestions, speech results, hashtags and channel queries. Outside Incognito the applet keeps up to 20 distinct recent searches per profile. It trims phrases, replaces line breaks with spaces and gives the heading and rows separate keys. Search filters and sorting operate on loaded rows. YouTube supplies extra filter links when available. Watch history has its own list and a link to YouTube for pause, resume and clear.

- [x] ✅ On a Samsung phone at `2e350d1`, guest search for `head` showed live suggestions and result filter labels. After Back and clearing the input, the Recent heading, saved `head` row and Clear all were visible. This path did not crash.
- [ ] On Android, search for `recent-header` and whitespace variants. Reopen Search, remove one query, cancel and confirm Clear all, and check that YouTube history stays separate.
- [ ] On Android, try recognized speech, denial, cancellation and a missing recognizer. Keep typing available and discard results for a search the viewer left.
- [x] ✅ On Samsung at `3d866e9`, Back returned the guest to search results from the channel. Selecting **Playlists** filtered the results, and a playlist opened.
- [ ] On Android, check suggestions, hashtag pages, other result types, alphabetical and reverse sorting, more results, site filters and fallback.
- [ ] On Android, find a watched video, cancel and confirm one removal on a fixture. Check pause confirmation, resume and clearing on YouTube. Check the layout with long histories.

## 12. Personal library

The **You** tab links to History, Watch later, Liked videos, Playlists and channel tools. Local search and sorting affect loaded rows. **Play shown** uses the displayed order, skipping unavailable videos. **Arrange playback** starts a local selection from the loaded playable rows. Tap in order, choose **Review order** and move or remove entries. Only Play replaces the current queue. YouTube handles playlist creation, persistent reordering, collaboration, purchases and available downloads.

- [ ] On Android, search and sort playlists, try Play shown, shuffle and restore YouTube order. Check removal of a video from an editable playlist, invitation options, Watch later and Liked videos restrictions.
- [ ] On Android, open channel creation or editing, purchases and Downloads on eligible test profiles. Check the return screen and unavailable cases.
- [x] ✅ On Samsung at `3d866e9`, a guest selected two rows in reverse order in **Arrange playback**. The count rose from one to two. In **Review order**, moving the second row up swapped the rows. After one local removal, Back restored the playlist. The run stopped before playback and included no edits to the source playlist.
- [ ] On Android, try filtered playlist rows and repeated videos. Check that Back preserves an existing queue. Reopen **Arrange playback**, play the selection and verify the queue follows the chosen order while the playlist on YouTube stays unchanged.
- [ ] Implement eligible offline downloads. Show size estimates for three qualities, status, expiry, renewal, individual removal and confirmed bulk removal. Provide network, quality, storage and suggested download settings.

## 13. Creating

Create opens YouTube for posts and playlists. Upload and Go live open Studio separately. The isolated browser lacks a file picker. **Copy upload link** provides a public address for a full browser.

- [ ] On Android, check the copied link, separate Studio sign-in, return to Create and recovery when outside links are unavailable. Check eligible and ineligible post and live options.
- [ ] Add file selection, upload drafts and progress outside Create. Handle interruptions, cancellation and retry without duplicate publishing.
- [ ] Add one-handed Short recording and editing. Request media, camera and microphone access at use and recover from denial.
- [ ] Add audience, visibility and scheduling controls with explicit publishing confirmation. Explain unmet streaming requirements and confirm ending a broadcast.

## 14. Creator library

**Your videos** opens a menu for Studio videos, analytics, channel editing, comment management and the dashboard. Studio has a separate sign-in.

- [ ] On Android, verify the selected account and channel on each Studio page, including missing channels and Back.
- [ ] Add an owner-only video list with visibility and performance. Support metadata editing and confirmed permanent deletion with reliable outcome checks on disposable fixtures.

## 15. Notifications and account controls

Time management shows today's local viewing and Shorts totals, break reminders, bedtime and a daily Shorts limit. App info opens Android settings. Choose **Notifications** and then open the bell on YouTube. Settings links to history, privacy and notification options, connected apps, reports, billing, feedback and help. Separate pages cover Google Account data, Takeout and Family Center help.

- [ ] On Android, compare totals across ads, pauses, backgrounding and midnight. Check that break and bedtime settings survive restart, reminders pause the video and playback resumes only on request.
- [ ] On Android, check notification entry, report history, connected app and unlink options, privacy, memberships, billing, feedback cancellation, help, data export and Family Center help. Check App info and Back.
- [ ] Add a grouped notification list, mention filtering, links to content and controls to suppress a source. Handle Android notification permission, categories, device alerts and email delivery.
- [ ] Check which site controls exist for subscription and playlist privacy, live rankings, paid chat celebrations and ad preferences. Expose supported choices.
- [ ] Provide language, location and Restricted Mode controls where supported. Distinguish applet preferences from YouTube settings.

## Recovery and device checks

The applet bundles Zen Maru Gothic for text and IBM Plex Mono for labels such as Recent. Navigation and player controls use outlined icons. Classic Dark uses a brighter red for text and icons than for button fills.

- [x] ✅ After an in-place update to the signed Dev v1 build at `f9f18c7` on a Samsung phone, the guest screen showed the Search and Sign in labels.
- [ ] On Android, check loading, guest, empty, offline, retry and expired session states. Distinguish buffering, ads, age limits, membership restrictions, unavailable videos and closed comments. Verify that private content stays hidden while the account is uncertain.
- [x] ✅ On a Samsung phone running YouTube Dev v1 at `3d866e9`, **Account > Settings > Appearance** initially showed Moksha for an existing guest profile. After each selection and app process restart, pixels on the same screen matched the chosen palette. Classic Light showed white and red, Classic Dark showed near-black, dark gray and red, and restoring Moksha brought back cream and maroon.
- [ ] On Android, verify that a fresh install starts with Moksha. Check that each other profile retains its own theme after a process restart.
- [ ] On Android, check larger text, icon contrast and the Welcome layout in all three themes. Check Reduce motion on the watch page, panels, menus and mini player.
- [ ] On Android, open Moksha Settings on Welcome, guest Home, during loading, at sign-in and after failure. With TalkBack, open it under Accessibility in Settings and check labels, focus order and return.
- [ ] On Android, open Licenses in Moksha Settings while offline and read both bundled font notices to the end. Verify that the shared viewer works in this applet.
- [ ] On Android, check browser availability without a companion. With a matching companion already present, switch to GeckoView, check separate sign-ins and return to WebView. Try Reader on an outside article, restore the original and return to the same list position.
- [ ] On Android, make a diagnostic recording with sample data. Check the timer and Stop across screens, preview and remove the test report, then confirm its actions disappear.
- [ ] On Android, inspect the launcher icon for centering and recognition.

### Startup and playback performance

- [x] ✅ On the same Samsung phone at `f9f18c7`, one cold launch with `am start -W` took 2,527 ms to first display. Android reported 26 janky frames out of 34 over 10 seconds. The Dev build was debuggable and network conditions varied. This run did not measure time to live content.
- [x] ✅ After an in-place update to signed Dev v1 at `3d866e9` on Samsung, one cold launch took 2,205 ms to first display. Android reported 22 janky frames out of 24 in the first 10 seconds. The build was debuggable and network conditions varied. These samples cannot establish a performance change.
- [ ] On Android, repeat cold launch, guest search, first playback and Back on the same phone and network for the baseline and candidate builds. Record first display, first live content and frame counts separately.

## Host checks

The [JVM tests](src/test/java/applet/JourneysTest.kt) and [page tests](tools/watch.test.mjs) cover helper logic and synthetic pages. Screen rendering, live accounts and playback on a device need separate checks.

- [x] ✅ Check first-visit and returning profile decisions, private guest status, theme decoding and fallback.
- [x] ✅ Check the 20-query limit, recency, blank phrases and duplicates after replacing line breaks. Check search, channel and hashtag paths.
- [x] ✅ Check the exclusive 24-hour cutoff, explicit dates, localized time labels and missing evidence. Check shelf-only creators, duplicate paths, distinct channels with the same name and nested rows on synthetic data.
- [x] ✅ Check that comment badges require a named author and a verification style or a check with a verification label. Reject lookalike text, membership, pins, owner status and creator hearts as evidence.
- [x] ✅ Check channel identity with a missing header or a Play all link. Distinguish explicit channel errors and missing page responses from empty content, rate limits and unrelated paths.
- [x] ✅ Check loaded result order, shelf keys, channel and progress filters, playlist context and sharing restrictions for system and private lists.
- [x] ✅ Verify animated thumbnail matching, network and motion restrictions, and which rows qualify for player startup.
- [x] ✅ Check shelf poll IDs, text and image choices, one discussion destination and its absence for malformed IDs or Incognito.
- [x] ✅ Check time parsing, passage bounds and outgoing message text. Exercise preview cancellation on replacement and ads, and pause at the selected media time.
- [x] ✅ Check that a playback draft orders duplicate occurrences separately, skips unavailable rows and drops playlist actions without changing the source list.
- [x] ✅ Check queue rotation and duplicate selection, transcript ordering and limits, seek boundaries, track labels and stale controls.
- [x] ✅ Check overdue, live and ended labels against synthetic timestamps. Reject stale refresh replies after an ad starts, the video changes or account proof disappears.
- [x] ✅ Check future schedule validation, once-daily bedtime logic and single-source Short sound links.
- [x] ✅ Check closed versus empty discussions, highlighted links, draft keys, stale reply requests and the difference between editing and moderation.
- [x] ✅ Check duplicate history targets, ambiguous feedback, refused or stale playlist responses and unique search filter links.
- [x] ✅ Check guest, Incognito, pending and mismatched account guards and the separation of Studio and Google destinations.
- [x] ✅ Compare the default Dev APK's browser trust file, Reader script and both bundled font notices with their inputs. All four files matched byte for byte.

### Distribution

- [ ] When verifying Lite for distribution, repeat the menu and recording checks with the shared renderer.
