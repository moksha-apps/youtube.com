# YouTube delivery and open work

The applet can play a video, search its transcript and share a timed link. Viewers can save a video to Watch later and remove the same entry in the app. Ratings and subscriptions require a matching control on the site. The [product guide](SPEC.md) describes the current experience.

The [screen inventory](#screen-inventory) covers 213 designs. **35 are done, 108 partial, 60 blocked and 10 handoffs.** These are design classifications. A working screen can depend on a website response nobody has seen on a device. A handoff can still lack a secondary control. The [flow checklist](#flow-checklist) covers all 93 journeys separately.

## Due in priority order

### 1. Protect the selected account and unfinished work

- [x] ✅ [People.kt](src/main/java/applet/People.kt) checks that the phone saved an ordinary account or guest choice. A refused write keeps the choice in the open window. Other windows use the last trusted list and ask who is watching. Missing choices prompt for a viewer and conflicting rows stay closed.
- [x] ✅ [Pages.kt](src/main/java/applet/Pages.kt) shows an unsaved choice and any damaged settings together. The viewer can continue or inspect the settings problem.
- [ ] With disposable data, refuse an ordinary save and a save after recovery. Check the sheet with damaged settings, read settings again and reopen in a new window. After a cold restart, check which account opens and whether recovery still asks for a choice.
- [ ] Exercise [Stores.kt](src/main/java/applet/Stores.kt) and [App.kt](src/main/java/applet/App.kt#L281) with disposable data. Interrupt each restore and removal step. Reopen in another window, then a new process. Verify no cleanup follows a refused change, no damaged copy is overwritten at the three-copy limit and no unrelated profile disappears. Confirm the warning before deleting shared damaged copies. Older unrecorded channels remain a cleanup gap.
- [ ] In [Drafts.kt](src/main/java/applet/Drafts.kt), [Comments.kt](src/main/java/applet/Comments.kt) and [Creating.kt](src/main/java/applet/Creating.kt), check keyboard composition, proof loss, a full disk, immediate reopen, rotation and process death. Require the latest confirmed text after restart. Keep unreadable drafts intact until explicit discard. A failed save can survive another window in memory only.

### 2. Verify playback and input under interruption

- [ ] Check [Player.kt](src/main/java/applet/Player.kt), [Audio.kt](src/main/java/applet/Audio.kt) and [site/player.ts](site/player.ts) against delayed reports, a silent page, unsupported mute, ambiguous media, ads, pause before start, loss of focus and a replacement video. Require no late sound, a usable stop action until silence and a fresh Play after ambiguous interruption. Check the small window and return from chat or an external page separately.
- [ ] At natural end check the named next item, late Cancel, covered controls, a changed suggestion, missing proof and a stale report. Require five usable countdown seconds, no advance after cancellation and no stalled automatic run. Check an explicitly empty final playlist batch separately from a missing answer.
- [x] ✅ [Shell.kt](src/main/java/applet/Shell.kt#L106) immediately shows the selected tab on rapid reversal. Back within a tab can still rewind.
- [x] ✅ On each visit [Feed.kt](src/main/java/applet/Feed.kt) checks the restored rows. [Desk.kt](src/main/java/applet/Desk.kt) checks visibility, list identity, readiness and pending filters before extending the list.
- [ ] Restore a tab whose last row fits on screen. Verify one request without a swipe, no jump in the restored position and no new requests from hidden tabs. Switch during a request, on failure and after changing topics.
- [ ] Repeat the long run of presses through the complete shell and the unavailable-page sample. Neither ran again on the final code. Check long presses, queued Back, immediate reopen, exit animations and touches behind real dialogs in [Touch.kt](src/main/java/applet/Touch.kt) and [Overlays.kt](src/main/java/applet/Overlays.kt). A frame callback alone cannot prove a window was drawn.
- [ ] Repeat rapid returns with distinct deeper pages. Two of twelve directed tab pairs with deeper pages could not be distinguished in the host run. Verify the visible page, selected tab and touch destination together with normal and reduced motion.

- [x] ✅ Open the queue without a running video. Use View after adding a video or a playlist, or View queue from a video menu. Count only real rows and omit the length when any duration is unknown.
- [ ] Add two copies of a video before starting playback. Move one past another video, remove it, select the remaining copy and cancel a mobile data question. Check that the order survives the cancellation. Confirm the count and duration after a removal.
- [x] ✅ Before playback, remove one of two copies with Repeat on. Repeat turns off and becomes unavailable.
- [ ] During playback, remove the current video from a queue of two with Repeat on. Confirm that Repeat turns off and the replacement waits for Play.

### 3. Close gaps in reading and layout

- [x] ✅ Match a suggestion to the search edit that requested it. Returning to the page, changing proof or typing the same words again starts a new request. The arrow puts the suggestion back in the field and requests keyboard focus.
- [ ] Check that suggestion replies, topic changes and filters match the current query, channel, video and request in [Search.kt](src/main/java/applet/Search.kt), [Sift.kt](src/main/java/applet/Sift.kt) and [site/browse.ts](site/browse.ts). Check deletion, retyping, reordered replies and a refused filter. Show no stale selection or false empty list.
- [ ] In [Filters.kt](src/main/java/applet/Filters.kt), verify localized counts and dates, the rolling 24-hour boundary and channels seen only in shelves. Keep partial activity counts explicit. Offer date-added and relevance orders only with reliable fields.
- [ ] Check text at 200% on a 360 dp screen, including picture labels, the mini player, Shorts description and confirmation buttons. Require readable actions and reachable focus with TalkBack, keyboard and touch. Check rotation with a flat phone and delayed sensor updates.
- [ ] Check simultaneous quality requests, refusal, speed restoration on release, caption translation, audio labels and live seek limits. Compare the requested choice with the actual picture, sound and text. See [PlayerSheets.kt](src/main/java/applet/PlayerSheets.kt) and [Controls.kt](src/main/java/applet/Controls.kt).

### 4. Repeat device checks at the edges of each flow

- [ ] In [Cards.kt](src/main/java/applet/Cards.kt), try a missing animation, scrolling, metered Wi-Fi, Data saver, Incognito, reduced motion and a foreground change. Check the one-second delay and that previews stop without starting player audio.
- [ ] In [Share.kt](src/main/java/applet/Share.kt), preview at different speeds. Interrupt with buffering, a seek, an ad and a video change. Restore Last preview over edits, check the replacement question and follow the shared start link past the named end.
- [ ] In [Broadcasts.kt](src/main/java/applet/Broadcasts.kt), compare an overdue start with a completed stream and a playable replay. Disconnect and change videos during refresh. Reject stale status without disturbing media.
- [ ] Check verified badges against pins, creator hearts and membership labels in [Comments.kt](src/main/java/applet/Comments.kt). In [Shorts.kt](src/main/java/applet/Shorts.kt), use previous and next accessibility actions through an ad. Require the details, sound and discussion to follow the current item.
- [ ] Search for `recent-header` and whitespace variants. Reopen Search, remove one query, cancel clearing and then confirm. Check that only the local list changes.
- [ ] Compare local viewing totals across pauses, ads, midnight and backgrounding. Verify saved reminders after restart and require a press to resume after a break. See [Desk.kt](src/main/java/applet/Desk.kt) and [Settings.kt](src/main/java/applet/Settings.kt).
- [ ] Check what YouTube offers for Restricted Mode, subscription and playlist privacy, ad preferences, paid chat celebrations, live rankings, email and device alerts. Verify each destination before adding a shortcut. The applet has no native switches for these.

## Decisions and external dependencies

- [x] ✅ The developer chose **Autoplay on by default**. Keep the viewer's switch and the countdown safeguards. Feed previews have a separate default.
- [ ] The developer still needs to say whether any account has Premium, whether to build an app language picker and what may remain visible during a sign-in re-check. Private content disappears immediately today. A Premium offer proves no entitlement.
- Community publishing and channel creation remain on YouTube. A saved draft never starts a submission by itself.
- [x] ✅ [Actions.kt](src/main/java/applet/Actions.kt) and [site/commands.ts](site/commands.ts) send one verified action at a time and keep an uncertain attempt across restarts. Check again asks for that exact result, saves a final answer locally before review and reads current ratings and subscription state separately. [Receipt review](src/main/java/applet/ReceiptReviews.kt) resumes for the original attempt after the same account returns. On Samsung, the video metadata carried the current video ID, both rating buttons exposed their pressed state and the Subscribe model identified the channel.
- [x] ✅ [CommentDraft](src/main/java/applet/Comments.kt) saves the encrypted draft before sending. [Posting](site/post.ts) checks the current video, comment form, parent for a reply, and exact text. The editor explains the channel requirement before typing and reads setup evidence without opening a form. The account setup route offers a separate copy action. On Samsung the observed account needed a channel. Setup was cancelled.
- [ ] Check an existing channel with permission to post a disposable comment and reply. Verify the editor shape, request and matching new ID, returned row, duplicate taps, interrupted cleanup, failure and read-only receipt lookup. No live post or reply has been verified. A missing form, nested reply without a known parent, or unsupported editor falls back to the original page. Restart recovery still blocks another submission to that destination if neither the host nor the page has conclusive evidence.
- [x] ✅ Restore a cached card’s route before opening its menu. On Samsung the app showed Search with the covered page still at Home. The lockup named the video by content ID and exposed More actions under the button model. Playback also hid its own toolbar from action checks. Synchronous reads now suspend just the applet’s visibility rule and restore it before input.
- [x] ✅ Saving from a cached Search card on Samsung added the video to Watch later. The sheet closed. Reopening that card’s menu showed Saved to Watch later and prevented a duplicate press.
- [x] The Home shortcut opened the private Watch later picker on Samsung. After Done, a fresh read showed the new entry. Removing it through the same picker restored the unchecked state. The card stayed in place. Some menus carry the edit only on the card. In that case a separate action in the visible menu must uniquely identify that same card.
- [x] ✅ The original Watch later menu supplied one remove action naming WL and the same setVideoId as the playlist row. On Samsung, opening the menu marked the underlying rows aria-hidden. The app now requires one attached row with both IDs and a nonempty layout, plus a visible removal button.
- [x] ✅ The page tests require one matching playlist, entry and removal operation before accepting YouTube's explicit success. A partial list cannot prove an entry is gone. Additions still require a fresh membership check. Tests reject a conflicting library control, mixed edits and a late positive check after refusal.
- [ ] Reopen **Saved to Watch later** on the same card and player. Check that the picker shows the confirmed entry, retries a failed check, and hides names when the account proof changes.
- [ ] Check Save to playlist on a Search result, a playing video and a Short. Check another list, close without saving, select Watch later and tap Done. Verify the changed list, a refusal, an interrupted check, a custom list with two copies and a return after using the original page. Check a cached card without an advertised edit and a player opened without a card. A live selector must identify the target video and unchecked playlist before a press. No custom playlist edit has been confirmed on a phone.
- [ ] Recheck rating a video after the page has scrolled. Verify that playback never jumps, the original page stays covered and applet controls refuse a second or stale target.
- [x] On Samsung, a video discussion that previously timed out loaded after checking the controls under the player cover. Reply opened a draft and requested channel setup. The site supplied no rating buttons for the sampled rows. The final build showed read-only counts, expanded replies and opened the subscription menu. Watch later was visible in the player. No vote, subscription change or message was sent.
- [ ] Verify comment thumbs in both directions, Unsubscribe, and Watch later from the player after changing videos. Interrupt a result, verify Check again only reads it and verify the note stays unresolved without a matching answer.
- [ ] Verify successful and rejected ratings, rating removal, subscribing and rejected Watch later changes with an authorized account. Compare fresh server state, switch video and account during preparation and interrupt after dispatch. Check Shorts and header layouts separately. A generic Save or an ambiguous menu still goes to the original page.
- Keep sign-in, security, membership, billing, moderation, reports, creator tools and account administration on their providers' pages. [Destinations.kt](src/main/java/applet/Destinations.kt) supplies entry points. Confirm the final destination and fallback when a form is missing. Opening a page proves no change.
- Native casting needs device discovery and a supported media source. The applet can open the YouTube app for pairing and playback. Offline playback needs provider support and a storage path. A picked file handle alone supplies no video timeline or transfer to Studio. The SDK controls browser menus and Android handles speech. A signed-in channel is needed to verify owner-only rows, alerts and creation. These blockers do not justify substitute success screens.

- [ ] Check the Play on sheet in a narrow window and in full screen. Open it with the YouTube app disabled, then installed. Require no sound from this applet after leaving. Pair and stop on YouTube with an available TV. Opening the app alone confirms neither step.

## Reactive reads

Feed and player lists share the SDK batch policy within each context. A refused request now stops when the start attempts end. It does not wait for a reply nobody promised. A failed suggestion lookup leaves keyboard Search available. Recheck proof replacement during decode and a rejected start on a slow connection. Do not infer a complete player or upload workflow from these checks.

## Device evidence

On Samsung, Help and feedback in You opened the applet’s help screen. Back restored the original scroll position. Account settings opened Watch history with the Videos and Shorts filters. This profile did not supply a channel handle. Your videos showed the Studio option. Verify the three public tabs on an account with an identified channel.

A channel post opened its discussion and one reply thread. Back restored the parent comment at its previous offset and then the channel’s Posts tab. This check covered the menus and navigation only.

One warm Home, More, Save to playlist and Back run on the starting Dev install had 40 janky frames out of 67. A run on `7fbcef9` had 33 out of 68. Median frame time was 19 ms and 15 ms respectively. Both 90th percentiles were 38 ms. These whole-process Android samples include sheet animation. They exclude first live content and cannot establish a general speed improvement.

On the upgraded default Dev app, filtered a search to Videos, opened two different results and paused each. Back restored the filter and mini-player. Opened Share and Comments without submitting. Closed the mini-player, visited Subscriptions and You, returned to the filtered list and opened and paused Shorts. No account switch or write was tested in this pass.

Removing an account and Finish removing were never exercised on a phone. The refused-removal sample used host data. The two-window sample refused a different change to the same list.

| Dev build | What the phone showed |
| --- | --- |
| `68013e2` | Deliberate public playback, pause, resume and Back to the mini player worked. |
| `974a720` | Live suggestions appeared. Speed changes and captions on and off worked. Automatic next stalled and landscape could persist on a flat phone. |
| `7115582` | First display after installation took 2,534 ms. Two searches, audible playback after a press, full screen by button, return to portrait and the mini player worked. Android Home and return were silent. The run avoided removal and rapid reversal. It did not cover automatic next, Shorts, captions or the offline list. |
| `694da60` | On Samsung, Home opened Play on. Link with TV code expanded the steps. Back returned to Home. Add to queue on a Home video and then View showed one waiting item with Repeat disabled. The run stopped before opening the external YouTube app. |
| `2c77783` | On Samsung, using the arrow beside a suggested search filled in the longer query. The field stayed focused and suggestions followed the new text. |
| `d14f8f1` | On Samsung, the Home video menu added the same video twice. View opened the queue before playback. After turning on Repeat and removing one copy, Repeat was off and disabled. The remaining copy was removed. No video was playing. |
| `787d79a` | On Samsung, Save to Watch later from cached Search closed the sheet. Reopening the same card’s menu showed Saved to Watch later with the action disabled. |
| `423e546` | On Samsung, Watch later had two videos. Choosing Remove from Watch later on the newly saved video showed a disabled Removing… action. The sheet closed and the applet refreshed to show only the original video. YouTube’s own playlist also showed just that video. |

### Switching tabs on Samsung

Each signed-in Dev run switched to You, Home, You and Home. The table shows Android's janky frames out of all frames, followed by the 90th percentile frame time. The first run and the next two runs on the same installation are separate.

| Build and transition | First run | Warm run 1 | Warm run 2 |
| --- | --- | --- | --- |
| Baseline before any upgrade, installed revision unverified | 52/80, 93 ms | No sample | No sample |
| `2c77783`, move only the marker and stop hidden feeds | 56/68, 150 ms | 43/50, 69 ms | 41/48, 57 ms |
| `384a5a2`, restored transition | 58/58, 250 ms | 34/48, 65 ms | 48/51, 53 ms |

The samples vary too much to establish a speedup. The applet keeps the original transition. These figures do not measure startup or time to live content.

### Checks on the changed journeys

These results describe the checked part of each journey. A phone check covers only the steps listed. A fixture uses synthetic data and does not establish that a live account can submit an action.

| Design journeys | Status | What was checked and what remains |
| --- | --- | --- |
| Browse, search and return (2.1, 2.8, 4.1, 11.1, 11.2) | Partial, phone checked | Search filtered to Videos, playback, pause and Back restored the same results and mini player. Two Samsung Dev checks of the motion change showed 17 late frames out of 20 and 17 out of 23 on Back. Opening the player still showed 107 late frames out of 139 and 91 out of 111. |
| Chapters and timestamp links (4.3, 4.5, 8.1) | Partial, fixtures | The target must name this recording and a time before its end. Fixtures check zero, ads, stale video IDs and malformed targets. Check shared short links, embed links, a live chapter and a linked comment while paused. |
| Watch later and playlist picker (2.5, 5.1, 12.6) | Partial, phone and fixtures | The picker loaded Watch later and a custom playlist on Samsung. Fixtures check exact removal receipts on paged lists, fresh membership after additions and refusal. No new live save or removal in this pass. |
| Playlist library (12.4) | Partial, fixtures | A header must match the playlist and direction. Check the next live read after saving or removing a playlist. |
| Recommendation feedback (2.6, 2.7) | Partial, fixtures | A receipt must identify one exact suggestion or channel. No live feedback, Undo or follow-up reason verified. |
| Subscriptions and ratings (3.3, 4.2, 10.3) | Partial, fixtures | The exact channel, button and submitted change must agree. Verify live changes and interrupted review with permission. |
| Queue (2.4, 6.1) | Partial, phone checked | A Home item remained in the queue after switching to You and back. Queue options opened the playlist picker for the same title without starting playback. Back returned through the options to that item. Removing it restored Home. Check reordering and repeat during playback. |
| Share and Shorts (5.3, 9.1, 9.2) | Partial, phone and fixtures | On Samsung a paused Short opened Share and its QR code, then Quality. Back returned from both. Check the original card's tab and public sharing separately. |
| Comments and replies (8.1 to 8.4) | Partial, phone and fixtures | On Samsung both local orders changed the discussion. A thread showed its replies. The editor explained channel setup before typing. Fixtures cover a confirmed first reply, delayed ordering, removed rows and a single return to the top per sort. No live post, reply or vote. |
| Notifications (15.1) | Partial, phone and fixtures | The bell showed an empty list and a YouTube link on Samsung. Grouped rows, filters, temporary hiding and exact linked comment IDs have regression checks. A real matching row is still needed. |

## Flow checklist

Each number identifies one design journey. The checks below describe where to stop or what to verify on a device. The screen tables give the code locations and individual gaps.

| Flow | Finish line or boundary |
| --- | --- |
| 1.1 Sign in | Return from Google to the verified channel or cancel safely. Channel choice stays on YouTube. |
| 1.2 Guest | Browse, reopen as guest and see prompts at private destinations. |
| 1.3 Switch | Hide the previous lists and drafts immediately. Reopen the saved choice after restart. |
| 1.4 Add | Resume an unfinished sign-in without replacing a working profile. |
| 1.5 Manage | Persist reorder by handle or move action. Link routing and cross-account alerts remain missing. |
| 1.6 Remove | Verify cancellation, interrupted cleanup and explicit completion with disposable profiles. |
| 1.7 Incognito | Check the indicator, local recent searches and return after exit or restart. Do not assume browser erasure. |
| 1.8 Expiry | Hide private rows, reconnect and reject a different channel until chosen. |
| 2.1 Browse | Test separate video and channel taps, shelf navigation and muted preview eligibility. |
| 2.2 Refresh | Pull down, accept new rows and recover from an offline refresh without mixing pages. |
| 2.3 Poll | Check that image and text choices open the applet's discussion without voting. Only the labeled voting action should open YouTube. |
| 2.4 Queue | Add one video or a loaded playlist. View, arrange and play a chosen occurrence before opening the player. |
| 2.5 Watch later | Reopen the card after saving and check for a confirmed result or a read-only review route. |
| 2.6 Feedback | Check Not interested on a Home or related card. If the option lacks its own data, the open menu must identify the card through a different action. Check the matching server response. No local Undo. |
| 2.7 Hide channel | Match the author’s channel ID and require separate confirmation. Check refusal and duplicate rows. |
| 2.8 Mini player | Drag down, restore, pause and dismiss. Check Create and the last row remain reachable. |
| 3.1 Channel | Select a creator, page through matching uploads and reset. |
| 3.2 Filter | Check Shorts, live, posts, progress and recent uploads across the time boundary. |
| 3.3 Manage subscriptions | Compare loaded activity with coverage. Change alerts on YouTube. Check unsubscribe against the exact channel. |
| 4.1 Control | Check scrub, double tap, hold, release, rotation, drag and Back. |
| 4.2 Subscribe | Check the player and channel header. Require the exact channel ID and confirmation. |
| 4.3 Chapters | Open details and seek to the selected chapter. |
| 4.4 Transcript | Search, scroll away, resume following, copy and retry missing cues. |
| 4.5 Links | Visit a tag or outside page and return to the same context without stray sound. |
| 4.6 Quality | Compare request, refusal and actual resolution on both network types. |
| 4.7 Speed | Confirm presets, temporary acceleration and restoration. |
| 4.8 Captions | Verify language, translation, styling and reset on real subtitles. |
| 4.9 Audio | Check a multilingual video and confirm the heard track. |
| 4.10 Timer | Check cancellation, expiry and continuation after a video change. |
| 5.1 Save | Check a playlist, change one supported choice and tap Done. Verify dismissal, a duplicate entry, an incomplete list and a lost confirmation. |
| 5.2 New list | Reach YouTube playlists. Creation stays there. |
| 5.3 Share | Check video, channel, eligible list and sound links, QR and embed output where offered. |
| 5.4 Clip | Verify a silent bounded preview and an unbounded shared link. Publish clips only on YouTube. |
| 5.5 Download | Check the availability link. No local file or progress. |
| 5.6 Report | Confirm the destination without claiming receipt. |
| 6.1 Queue | Move duplicates, repeat, remove and clear without stopping the current video. |
| 6.2 Autoplay | Exercise Play now, Cancel and natural advance with the same named target. |
| 6.3 Playlist | Check Play all, Shuffle, unavailable rows and the final item with Autoplay off. |
| 6.4 TV | Open Play on, expand the TV code steps or choose This phone. Open the YouTube app for pairing and playback. Verify local silence and the missing app message. |
| 7.1 Live | Check live edge and guest chat. Write only on the site. |
| 7.2 Chat view | Verify mode, timestamps, scrolling away and Jump to latest. |
| 7.3 Super Chat | Leave rules and payment on YouTube. |
| 7.4 Premiere | Check schedule refresh and calendar handoff. No YouTube reminder. |
| 8.1 Read | Compare supplied sorts, empty, closed and paged threads. |
| 8.2 Comment | Recover draft after Back. Confirm the new comment ID before clearing text. |
| 8.3 Reply | Require the selected comment and its original thread, request and new reply ID. Check reply to a reply, stale thread, changed account and an empty handle suggestion. Reject late replies. |
| 8.4 Comment menu | Check copy, channel and eligible links. Check a rating on an identified row. Reports go to YouTube. |
| 8.5 Manage own comment | Verify the original destination. Editing and deletion stay there. |
| 9.1 Watch | Swipe both ways, pause and hold. Check rating and undo on the active Short. |
| 9.2 Details | Read the settled description and return to the same Short. |
| 9.3 Skip | Swipe without sending feedback. Open YouTube for negative feedback. |
| 9.4 Sound | Follow an unambiguous sound and check related items. Reuse is external. |
| 9.5 Remix | Explain recording limits and open the original Short. |
| 9.6 Limit | Verify stopping, an override for today and next-day reset. |
| 10.1 Channel | Check tabs, About, links, sharing and an empty channel. |
| 10.2 Bell | Open channel settings on YouTube. No inferred alert level. |
| 10.3 Unsubscribe | Cancel the question, then confirm from a channel and from the player. Check that only the named channel changes after YouTube confirms. |
| 10.4 Channel search | Keep the scope through submission, results and Back. |
| 10.5 Hide user | Leave moderation to the channel owner on YouTube. |
| 10.6 Post | Open a thread, read more replies, copy text and visit the author's channel. Check Back, a refreshed post, a missing parent and loss of account proof. Posting and rating remain on YouTube. |
| 10.7 Join | Check the original channel route. Membership stays external. |
| 11.1 Search | Type, erase, reuse, submit and return with the keyboard closed. |
| 11.2 Filters | Apply, reset and check no results against the latest query. |
| 11.3 Voice | Check recognized text, cancellation, missing speech service and settings. |
| 11.4 Recent | Remove one or clear all locally without claiming a site deletion. |
| 11.5 Hashtag | Check real images, result tabs and return position. |
| 11.6 History | Find a loaded visit. Confirm only a unique watch history action. Keep ambiguous row removal unavailable. |
| 11.7 Clear history | Open site history controls. Local search clearing is separate. |
| 11.8 Pause history | Leave the switch and confirmation on YouTube. |
| 12.1 Own channel | Handle a missing channel. Creation waits and editing opens Studio. |
| 12.2 Find playlists | Check available sorts and site order when dates are absent. |
| 12.3 Order videos | Arrange a temporary selection without changing the saved playlist. |
| 12.4 Manage playlist | Verify library Save and Remove on an identified playlist, then check sharing restrictions and site edit or delete routes. |
| 12.5 Collaborate | Open the owner page. No local invitation. |
| 12.6 Watch later | Remove the newly saved entry and compare the remaining list with YouTube. Check playback, shuffle and progress on a complete list. |
| 12.7 Downloads | Check site availability without promising offline playback. |
| 12.8 Delete downloads | Blocked without an offline library. |
| 13.1 Upload | Save details and copy text. Pick and upload the file in Studio. |
| 13.2 Schedule | Validate the future date locally. Re-enter visibility and scheduling details in Studio. |
| 13.3 Leave draft | Check Keep and Discard, then reopen from Create or Your videos. |
| 13.4 Post | Recover one text, poll or quiz draft. Publishing waits. |
| 13.5 Create Short | Recover caption and choices. Recording and upload remain external. |
| 13.6 Broadcast | Open Studio for eligibility, setup, streaming and stop. |
| 14.1 Statistics | Verify the Studio account and analytics destination. |
| 14.2 Edit | Check the Studio inventory route and account before editing there. |
| 14.3 Delete | Leave selection, confirmation and outcome in Studio. |
| 15.1 Notifications | Search loaded rows, filter mentions, open a linked comment and undo a temporary hide. Account changes stay on YouTube. |
| 15.2 Permission | Blocked without applet push support. |
| 15.3 Daily limit | Save a duration and verify it on return. |
| 15.4 Break | Check pause, reminder dismissal and subsequent playback. |
| 15.5 Connections | Open account sharing. Unlink only on the provider page. |
| 15.6 Language | Verify the site route for language and location. App translation awaits a decision. |
| 15.7 Help | Check help and the fallback route to feedback. No local submission. |

## Screen inventory

**Done** means the applet implements the principal screen behaviour. **Partial** identifies missing controls, differences or unresolved checks. **Blocked** means a required capability, site field or account state is absent even if a related link exists. **Handoff** means the applet takes the viewer to the provider to finish. The two About screens have separate identifiers. Cast on Home, Subscriptions, You, channels and the player opens YouTube for TV selection. This still leaves the local receiver list and TV remote missing on the affected designs.

### Start and accounts

See [Welcome.kt](src/main/java/applet/Welcome.kt), [Cover.kt](src/main/java/applet/Cover.kt), [App.kt](src/main/java/applet/App.kt), [Accounts.kt](src/main/java/applet/Accounts.kt), [People.kt](src/main/java/applet/People.kt), [Stores.kt](src/main/java/applet/Stores.kt), [Proof.kt](src/main/java/applet/Proof.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Welcome `Main` | ✅ Done | Choose Google or guest, or open settings. |
| Google sign-in page `Websignin` | Partial | Google handles entry. Check the SDK toolbar, cancellation and return. |
| Choose a channel `Pickchannel` | Blocked | YouTube chooses the channel. No verified list of alternatives reaches the applet. |
| Signed-out home `Signedout` | Partial | Browse as a guest and sign in from Home. |
| Session ended `Expired` | Partial | Return to guest viewing and reconnect from the banner. |
| First load `Firstload` | Partial | Placeholders precede topics. The Cast handoff becomes available when the main bar opens. |
| Account switcher `Accounts` | Partial | Only the open profile supplies activity. Other accounts have no unread counts. |
| Manage accounts `Manageacc` | Partial | Reorder by dragging or move actions. No defaults for incoming links. |
| Account options `Accopts` | Partial | Choose the profile and open its options. No alerts across closed accounts. |
| Remove account `Accremove` | Partial | Confirm local removal. Check browser cleanup separately and warn about untracked channels. |
| Incognito on `Incog` | ✅ Done | A separate session shows the private viewing indicator. |
| Turn off incognito `Incogoff` | Partial | Leaving restores the regular profile. Browser data can remain. |

### Home and subscriptions

- [ ] Stop a Home card beside Create. Check the four action targets with the mini player open and closed. Comments should open the correct video. Save and Share should preserve the current player and return position.

See [Feed.kt](src/main/java/applet/Feed.kt), [Cards.kt](src/main/java/applet/Cards.kt), [Menus.kt](src/main/java/applet/Menus.kt), [Filters.kt](src/main/java/applet/Filters.kt), [Heads.kt](src/main/java/applet/Heads.kt), [Posts.kt](src/main/java/applet/Posts.kt), [Feeds.kt](src/main/java/applet/Feeds.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Home `Home` | Partial | Browse cards or pull to refresh. |
| Topic chosen `Hometopic` | Partial | Select a supplied topic and inspect the refreshed rows. |
| Shorts and live in the feed `Homeshelf` | Partial | Open a Short or live card from a shelf. |
| Mini player `Homemini` | Partial | Restore or close the player above the navigation bar. |
| Fresh videos ready `Homenew` | Partial | Accept new rows without losing the active feed. |
| Post and poll in the feed `Homepost` | Partial | Poll choices open the post here. Vote on YouTube. Check an existing selection on a device. |
| Video menu `Vidmenu` | Partial | Queue, share, check playlists and save to Watch later. Give feedback on an identified suggestion. No download. |
| Added to queue `Queued` | Partial | View opens the queue even before playback. Check the notice above the mini player. |
| Saved to Watch later `Wlsaved` | ✅ Done | On Samsung, the sheet closed and the card menu showed Saved on reopening. |
| Not interested `Notint` | Partial | [Feedback](src/main/java/applet/Feedback.kt) checks the card, open menu and receipt. Live verification due. No Undo. |
| Tell us why `Why` | Blocked | No verified follow-up reason form or receipt. |
| Channel hidden `Notchan` | Partial | The byline, card and menu must agree. No Undo. Live verification due. |
| Post menu `Postmenu` | Partial | Open comments, share, copy the text or link and visit the channel here. Feedback and reports use YouTube. |
| Subscriptions `Subs` | Partial | Browse recent uploads and select a channel. |
| Shorts from subscriptions `Subshorts` | Partial | Filter the subscription feed to Shorts. |
| No subscriptions `Subsempty` | Partial | Check the empty message after loading finishes. |
| One channel `Subsone` | Partial | Filter by channel here. Change alerts on YouTube. |
| All subscriptions `Allsubs` | Partial | The list lacks a reliable bell level for each channel. |
| Sort `Subsort` | Partial | New activity covers loaded uploads. YouTube supplies no relevance rank here. |
| Offline `Offline` | Partial | Retry is available. No offline library. |
| Could not load `Loaderr` | Partial | Retry the list or open the original page where offered. |
| Watch history off `Histoff` | Partial | Search or open history settings. |

### Watching and links

See [WatchPage.kt](src/main/java/applet/WatchPage.kt), [Controls.kt](src/main/java/applet/Controls.kt), [Player.kt](src/main/java/applet/Player.kt), [Description.kt](src/main/java/applet/Description.kt), [PlayerSheets.kt](src/main/java/applet/PlayerSheets.kt), [CaptionStyle.kt](src/main/java/applet/CaptionStyle.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Video page `Watch` | Partial | A supported card brings Watch later into the player. Rate or subscribe in the player. Check playlist membership. No download. |
| Subscribed `Subscribed` | Partial | Wait for confirmation before switching to Subscribed. Verify the channel before unsubscribing. |
| Controls visible `Watchctl` | Partial | Check control timeout and real suggestion chips. No download. |
| Double-tap skip `Watchskip` | Partial | Check jump feedback against the configured interval. No download. |
| Sleep timer ran out `Sleepend` | Partial | Check pause and the extension offer. No download. |
| Minimised `Mini` | Partial | Tap or drag up to restore and drag down to close. Back reveals the previous results. The mini player stays ready behind Watch. Check frame times and cancelled drags while Search and caption layout wait for it to settle. |
| Full screen, landscape `Full` | Partial | Expand by gesture or button and return to portrait. |
| Description `Desc` | Partial | Check exact counts and dates. Music credits need a confirmed field. |
| Description, links and products `Descmore` | Partial | Follow supplied links. A [timestamp](src/main/java/applet/Moments.kt) can seek the current recording. Production disclosures need a verified source. |
| Chapters `Chapters` | ✅ Done | Tap to seek and close the chapter list. |
| Transcript `Transcript` | ✅ Done | Search, follow, copy or seek by cue. |
| Link with the video `Desclink` | Partial | Check return to the same video through the SDK browser. |
| Page won't open `Desclinkfail` | Partial | The SDK owns navigation errors after opening. Check a refused launch too. |
| Playing while you read `Desclinkmin` | Blocked | The SDK overlay cannot become an applet-controlled floating reader. |
| Page options `Desclinkmenu` | Blocked | Browser page actions belong to the SDK. |
| Player settings `Pset` | Partial | No verified stable volume, voice boost or annotation controls. |
| Quality `Quality` | ✅ Done | Request a listed quality and compare the reported picture with the request. |
| Playback speed `Speed` | ✅ Done | Choose speed. A refused request should leave the saved choice alone. |
| Captions `Captions` | ✅ Done | Choose a track or search translations. Wait for the player to confirm. |
| Caption style `Capstyle` | ✅ Done | Preview and reset size, colour, background, font and edge. |
| Audio track `Audiotrack` | ✅ Done | Choose a supplied track. Extra labels depend on YouTube. |
| Sleep timer `Sleep` | ✅ Done | Set or cancel a playback timer. |

### Saving, sharing and reporting

See [Actions.kt](src/main/java/applet/Actions.kt), [Share.kt](src/main/java/applet/Share.kt), [Qr.kt](src/main/java/applet/Qr.kt), [Menus.kt](src/main/java/applet/Menus.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Save to playlist `Save` | Partial | [Save to](src/main/java/applet/SaveVideo.kt) checks membership. Change one supported list at a time. Generic Save and new playlists need YouTube. |
| New playlist `Plnew` | Blocked | Creation needs a verified signed-in form and result on YouTube. |
| Share `Share` | Partial | Preview a video or Short link, copy it, show a QR code or open Android sharing. Clip creation stays external. |
| Clip `Clip` | Partial | A named passage shares a start link and written end time. No public clip. |
| Download quality `Dlq` | Blocked | No supported download quality selection. |
| Downloading `Dling` | Blocked | No offline media transfer or progress. |
| Download needs Premium `Dlno` | Blocked | No verified download entitlement. A Premium link is inconclusive. |
| Report video `Report` | Blocked | Open the video for YouTube's report form. |
| Report details `Report2` | Blocked | Reasons and supporting details stay on the site. |
| Report sent `Reported` | Blocked | No receipt reaches the applet. |

### Queue, broadcasts and player states

See [Queue.kt](src/main/java/applet/Queue.kt), [Arrange.kt](src/main/java/applet/Arrange.kt), [Player.kt](src/main/java/applet/Player.kt), [Broadcasts.kt](src/main/java/applet/Broadcasts.kt), [Chat.kt](src/main/java/applet/Chat.kt), [Controls.kt](src/main/java/applet/Controls.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Queue `Queue` | ✅ Done | Move or remove occurrences and select what plays next. |
| Queue options `Queuemenu` | Partial | Clear the queue or pick a video and confirm a playlist change. Check each unique video separately. Creating a playlist for the entire queue still needs YouTube. |
| Clear queue `Queueclr` | Partial | The question distinguishes waiting videos from an active player. Check immediate reopening and keeping the current video. |
| Up next `Upnext` | Partial | Check that only usable Cancel time counts and a changed target restarts the count. |
| End of video `Endscreen` | Partial | Check replay, Play now and cancellation at a real natural end. No download. |
| Playing from a playlist `Plplay` | Partial | Verify uninterrupted list advance and a confirmed final batch. No download. |
| Live stream with chat `Live` | Partial | Read eligible guest chat. Participation opens YouTube. |
| Chat view `Livechatmode` | ✅ Done | Switch between Top chat and every message when offered. |
| First message rules `Liverules` | Blocked | YouTube presents its rules before participation. |
| Super Chat page `Superchat` | Blocked | YouTube controls eligibility, payment and receipt. |
| Upcoming premiere `Premiere` | Partial | Show the scheduled time. No reliable premiere distinction. Notify me opens a calendar. |
| Stream ended `Liveend` | Handoff | Show the end and suggestions here. Subscribe on YouTube. |
| Buffering `Buffer` | Partial | Distinguish waiting from failure with slow media. No download. |
| Age check `Agegate` | Partial | Check the offered continuation with a real restriction. No download. |
| Members only `Members` | Partial | Show the access message and provider route. No download. |
| Ad playing `Ad` | Partial | The site supplies ad controls. Check silence and transition with a real ad. |
| Video unavailable `Unavail` | Partial | Portrait and landscape offer Home, retry and the original page. Check rotation, a saved Home search, an open editor and large text on a device. |
| Membership page `Join` | Blocked | YouTube handles eligibility and payment. |
| Cast `Cast` | Handoff | [Play on](src/main/java/applet/Cast.kt) explains pairing, opens YouTube Home and lists no unverified devices. |
| Playing on TV `Casting` | Blocked | No connected TV session for remote control. |

### Comments

See [Comments.kt](src/main/java/applet/Comments.kt), [Drafts.kt](src/main/java/applet/Drafts.kt), [Actions.kt](src/main/java/applet/Actions.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Comments `Comments` | Partial | Read comments and post through a verified form. Rate a matched comment here. Check the fallback for a missing vote control. |
| Replies `Thread` | Partial | Read replies and use the parent's own form. A fixture covers a first reply returned for an unopened thread. Verify a live submission on a channel with permission. |
| Sort comments `Csort` | Partial | Verify YouTube's order after a chip press. Sort loaded rows by displayed age or likes, with a separate load more action. Timed needs a live example. |
| No comments `Cempty` | Partial | Explain empty discussions. Check whether the first comment has a matching form. |
| Comments off `Coff` | ✅ Done | Distinguish comments turned off from an empty thread. |
| Write a comment `Cwrite` | Partial | Save, post or discard a draft. Offer copy when setup or the form requires it. |
| Reply `Creply` | Partial | Keep a draft per target. Check the close button, suggested handle, restored text and posting form before sending. Verify a confirmed child reply appears in the original thread. |
| Comment posted `Cposted` | Partial | Confirm a new comment ID and show a returned row. Live verification due. |
| Comment failed `Cfail` | Partial | Keep drafts on failure. Check again reads without resending. |
| Comment menu `Cmenu` | Handoff | Copy or visit a channel here. Open the site for translation and reports. |
| Your comment `Cmine` | Blocked | Edit through the site. A moderation menu alone proves no authorship. |
| Delete comment `Cdel` | Blocked | YouTube confirms deletion. No verified local outcome. |

### Shorts

See [Shorts.kt](src/main/java/applet/Shorts.kt), [Player.kt](src/main/java/applet/Player.kt), [Overlays.kt](src/main/java/applet/Overlays.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Short `Shorts` | Partial | Swipe to browse. Back returns to the card’s tab. Share a Short link, rate and subscribe with matching controls and check playlist membership. Unsupported saves open YouTube. |
| Liked and paused `Shliked` | Partial | Double-tap to like the current Short. Tap to pause. |
| Comments on a short `Shcomments` | Partial | Read and draft here. Posting needs a matching form on the current Short. |
| Short menu `Shmenu` | Handoff | Change quality, speed or captions here. Open the Short for feedback or reporting. |
| Short description `Shdesc` | ✅ Done | Open the description. Check overlap after the Android sheet settles. |
| Skipped `Shni` | Blocked | A swipe moves on. No verified negative feedback control. |
| Sound page `Sound` | Partial | Explore related Shorts. Use sound depends on the original page. |
| Remix `Remix` | Blocked | Explain options. Recording and editing require YouTube. |
| Daily limit reached `Shlimit` | ✅ Done | Stop at the daily limit and offer a choice. |

### Search

See [Search.kt](src/main/java/applet/Search.kt), [Sift.kt](src/main/java/applet/Sift.kt), [Feed.kt](src/main/java/applet/Feed.kt), [Filters.kt](src/main/java/applet/Filters.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Search `Search` | ✅ Done | Enter a query or reuse a recent search. |
| Suggestions `Typing` | Partial | The current request supplies words and a possible channel. Verify a live channel suggestion and reopening a dismissed keyboard. |
| Voice search `Voice` | Blocked | Android handles speech. No in-app recorder or microphone permission. |
| Microphone off `Voicedeny` | Partial | No result can mean several things. Offer Android settings without claiming refusal. |
| Clear recent `Searchclr` | Partial | Confirm local clearing. YouTube keeps its own history. |
| Results `Results` | Partial | Read results and use the identified channel header for subscriptions. Check unknown states on a device. |
| Filters `Filters` | ✅ Done | Choose type, duration, date, features and order. Reset before applying. |
| Filtered results `Resfilter` | ✅ Done | Review active filters and remove an individual choice. |
| No results `Resnone` | ✅ Done | Explain an empty result and allow another query. |
| Loading results `Resload` | ✅ Done | Show progress while the current query waits. |
| Hashtag page `Hashtag` | ✅ Done | Open a tag and browse its results. |

### Channels and posts

See [Heads.kt](src/main/java/applet/Heads.kt), [Feed.kt](src/main/java/applet/Feed.kt), [Menus.kt](src/main/java/applet/Menus.kt), [Posts.kt](src/main/java/applet/Posts.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Channel home `Channel` | Partial | Browse tabs and subscribe with a verified header control. |
| Posts `Chposts` | Partial | Open a poll or discussion here. Vote on YouTube. |
| Videos `Chvideos` | Partial | Browse channel uploads. |
| Shorts `Chshorts` | Partial | Open the channel's Shorts. |
| Live `Chlive` | Partial | Browse supplied broadcasts. |
| Podcasts `Chpods` | Partial | Open podcast collections where supplied. |
| Playlists `Chlists` | Partial | Browse channel playlists. |
| Notification level `Bellsheet` | Blocked | No confirmed alert levels or changes for this signed-in channel. |
| Unsubscribe `Unsub` | Partial | Confirm the channel in the app. The command checks the same channel in YouTube’s dialog. Verify both directions on a device. |
| About `Chabout` | ✅ Done | Read supplied details and links. Explain a failed request for more. |
| Search in channel `Chsearch` | ✅ Done | Search within the channel. Wait for completion before reporting a count. |
| Channel menu `Chmenu` | Handoff | Open the channel for moderation. Availability depends on the viewer. |
| Hide user `Chblock` | Blocked | No verified owner control or outcome for hiding a user. |
| Post and comments `Postpage` | Partial | [Replies](src/main/java/applet/PostReplies.kt) use the [matching post and parent](site/postReplies.ts). Check a live thread, pagination and return position on Android. The comment menu offers Copy text and Go to channel. Writing and reactions use YouTube. |
| Channel with nothing yet `Chempty` | Partial | Show an empty channel. Subscribe when the header identifies it. |

### You, history and playlists

See [Feed.kt](src/main/java/applet/Feed.kt), [Heads.kt](src/main/java/applet/Heads.kt), [Filters.kt](src/main/java/applet/Filters.kt), [Menus.kt](src/main/java/applet/Menus.kt), [Arrange.kt](src/main/java/applet/Arrange.kt), [Destinations.kt](src/main/java/applet/Destinations.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| You `You` | Partial | The signed-in library offers the Cast handoff. |
| You, signed out `Yousout` | ✅ Done | Offer sign-in and settings to a guest. |
| Your channel `Mychannel` | Partial | Show a known channel. Open Studio to manage videos or edit. |
| Edit channel `Editch` | Blocked | Edit the channel in Studio with a verified owner. |
| Create a channel `Createch` | Blocked | Channel creation needs YouTube and remains deferred. |
| History `History` | Partial | On Samsung, You, History, View all and a video menu opened the in-app review. Cancel returned to the same rows. Check the processed reply, stale menu, duplicate videos and refreshed list with disposable history before claiming live removal. |
| Search history `Histsearch` | ✅ Done | Search available history entries. |
| History empty `Histempty` | ✅ Done | Explain an empty history separately from load failure. |
| History options `Histmenu` | Handoff | Open the relevant history controls on the site. |
| Clear history `Histclr` | Blocked | Clear watch history through YouTube. |
| Pause history `Histpause` | Blocked | Change history recording on the site. |
| Your comments `Mycomments` | Blocked | Open the provider's comment history. |
| All playlists `Playlists` | Partial | Browse collections locally. Create on YouTube. |
| Sort playlists `Plsort` | Partial | Use site order when playlist creation dates are missing. |
| Sort videos `Plvsort` | Partial | Sort by available metadata. No reliable date added. |
| Playlist `Playlist` | Partial | Play and remove one identified entry. Verify two copies in a custom playlist. No download. |
| Playlist menu `Plmenu` | Partial | Search, share and save eligible lists. Edit and collaborate externally. |
| Edit order `Pledit` | Blocked | Arrange playback changes this run only. Persistent order needs an owner control. |
| Playlist details `Pldetails` | Blocked | Edit the name and description on YouTube. |
| Collaborate `Plcollab` | Blocked | Invitations require the website's collaboration controls. |
| Delete playlist `Pldel` | Blocked | The site owns delete confirmation and result. |
| Watch later `Wl` | Partial | Samsung confirmed removal of one entry in the app. Recheck refresh after removal on the website. |
| Watch later options `Wlmenu` | Handoff | Count progress only on a complete list. YouTube decides which watched items to remove. |
| Empty playlist `Plempty` | ✅ Done | Show the list header and empty state. |
| Downloads `Downloads` | Blocked | The site link cannot provide a local offline library. |
| No downloads `Dlempty` | Blocked | Without a local inventory the applet cannot confirm an empty library. |
| Movies and memberships `Purchases` | Blocked | YouTube owns purchases and membership records. |

### Create and creator library

See [Creating.kt](src/main/java/applet/Creating.kt), [Drafts.kt](src/main/java/applet/Drafts.kt), [Destinations.kt](src/main/java/applet/Destinations.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Create `Create` | Partial | Prepare text locally. New playlists and live production open elsewhere. |
| Pick a video `Uploadpick` | Blocked | The SDK handle lacks file details and cannot pass into Studio. |
| Trim `Uptrim` | Blocked | No video frames or duration for trimming. |
| Video details `Updetails` | Partial | Save text and options without a thumbnail or upload. |
| Visibility `Upvis` | Partial | Save visibility and a future day. Repeat scheduling in Studio. |
| Audience `Upaud` | Handoff | Record answers locally. Repeat them in Studio. |
| Uploading `Uploading` | Blocked | Studio returns no transfer progress. |
| Upload stopped `Upfail` | Blocked | Recovery for a failed transfer stays in Studio. |
| Leave the upload `Updiscard` | Partial | Keep or discard the local draft. Check repeated prompts and interrupted saves. |
| Record a Short `Shortcam` | Blocked | No camera or Short editor here. |
| Post a Short `Shortpost` | Partial | Save caption and choices locally. No footage or publication. |
| Go live `Golive` | Blocked | Start broadcast setup in Studio. |
| Live not ready `Livecheck` | Blocked | Only Studio can confirm streaming eligibility. |
| You're live `Livenow` | Blocked | No local capture, encoder or broadcast controls. |
| End stream `Liveendq` | Blocked | Stop the broadcast and confirm its end in Studio. |
| Create a post `Postnew` | Partial | Draft text, poll or quiz. Media and publishing need YouTube and a channel. |
| Your videos `Myvideos` | Partial | With a known handle, browse the channel’s Videos, Shorts or Live tabs. Private uploads and editing require Studio. Local drafts remain separate. |
| Video numbers `Myvideo` | Blocked | Studio supplies analytics. |
| Your video menu `Myvmenu` | Blocked | Use Studio to manage a published video. |
| Delete video `Myvdel` | Blocked | Only Studio handles permanent deletion. |
| Studio page `Studio` | Partial | Open Studio separately. Browser controls and sign-in can differ. |

### Notifications and settings

See [Settings.kt](src/main/java/applet/Settings.kt), [Feed.kt](src/main/java/applet/Feed.kt), [Menus.kt](src/main/java/applet/Menus.kt), [Destinations.kt](src/main/java/applet/Destinations.kt), [Desk.kt](src/main/java/applet/Desk.kt).

| Design screen | Status | Behaviour or remaining gap |
| --- | --- | --- |
| Notifications `Notif` | Partial | Read grouped rows, filter English mentions or unread items and search loaded text. Check a linked comment on a live notification. |
| Notification menu `Nmenu` | Partial | Hide one row for the current visit, undo or show all. Account hiding, muting and settings stay on YouTube. |
| No notifications `Notifempty` | ✅ Done | Explain an empty list and offer settings or YouTube. |
| Allow notifications `Pushask` | Blocked | No applet push registration or permission flow. |
| Settings `Settings` | Partial | Local preferences sit beside site links. Family Center opens help. |
| Account `Setacc` | Partial | Open the known channel and watch history here. The account ID needs the provider page. |
| Google Account page `Googleacc` | Handoff | Open Google Account in the external browser. Check its identity separately. |
| Time management `Settime` | ✅ Done | Compare rolling daily averages and set break or bedtime reminders. |
| Shorts limit `Shlimitset` | ✅ Done | Choose a daily allowance or turn the limit off. |
| Break reminder `Breaknow` | Partial | Check pause and return. The player lacks downloads. |
| Notifications `Setnotif` | Blocked | Account notification controls stay on YouTube. |
| Privacy `Setpriv` | Blocked | YouTube manages privacy preferences. |
| Connected apps `Setconn` | Blocked | Review and unlink connections on the provider page. |
| Billing page `Billing` | Handoff | Open purchases and memberships on YouTube. |
| Family Center page `Family` | Blocked | Only the help destination is known. |
| Playback `Setplay` | Partial | Ambient colour uses a thumbnail already in memory. Check all themes, a missing poster, account loss and Reduce motion. No background audio setting, stable volume, cards, annotations or preferred languages. |
| Skip length `Skipset` | ✅ Done | Choose a skip interval and network quality preferences. |
| Video quality `Setquality` | ✅ Done | Choose a skip interval and network quality preferences. |
| Preferred languages `Langpref` | Blocked | YouTube manages preferred languages. |
| Downloads `Setdl` | Blocked | No offline library to configure. |
| Delete downloads `Dlclr` | Blocked | No downloaded files to clear. |
| Data saver `Setdata` | Partial | Control mobile playback and previews. No uploads to restrict. |
| Accessibility `Seta11y` | ✅ Done | Adjust control timeout, captions and motion. |
| Language and location `Setlang` | Blocked | Open site settings for language and region. |
| Location `Locpick` | Blocked | The provider owns location selection. |
| Language `Langpick` | Blocked | English text needs resources, translations and a decision on supported languages. |
| Your data in YouTube `Yourdata` | Blocked | Open Google Account for YouTube data. |
| Report history `Rephist` | Blocked | Open YouTube for report history. |
| Help and feedback `Help` | Partial | You and Settings open the same help screen. Feedback still leads to the account menu. Confirm a direct form. |
| Send feedback `Feedback` | Blocked | No verified feedback form or receipt here. |
| Original page `Original` | Partial | The SDK owns browser options. |
| About `About` | ✅ Done | Read app information and licence notices. |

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
- [x] ✅ Keep a known unsubscribed state in Search, reject conflicting channel answers, bind the confirmation to its channel or video and select the supplied count for each rating.
- [ ] From Search, All subscriptions, a channel and the player, check the channel name and Cancel. Reopen the question, change videos or leave the app and confirm no action reaches another channel. Check an account with no supplied subscription state.
- [x] ✅ Check duplicate history targets, ambiguous feedback, refused or stale playlist responses and unique search filter links.
- [x] ✅ Check guest, Incognito, pending and mismatched account guards and the separation of Studio and Google destinations.
- [x] ✅ Compare the default Dev APK's browser trust file, Reader script and both bundled font notices with their inputs. All four files matched byte for byte.

### Distribution

- [ ] When verifying Lite for distribution, repeat the menu and recording checks with the shared renderer.
