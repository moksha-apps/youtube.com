# YouTube interaction priorities

This list ranks all 93 journeys in the December 28 design. Frequency is an estimate based on repeated actions in a session. Within each group, work that keeps a common action in the applet comes first. Keep working steps as regression checks. The [delivery checklist](../TODO.md) tracks implementation separately.

For each action, check the account and destination before acting. On return, check the result and the original reading position. Preserve unfinished work if the outcome is uncertain.

## P0. Everyday actions and safe return

| Flow | User goal |
| --- | --- |
| 2.5 | Save a video to Watch later |
| 5.1 | Save a video to playlists |
| 8.2 | Write a comment |
| 8.3 | Reply to a comment |
| 8.4 | Act on someone's comment |
| 4.2 | Subscribe from a video |
| 10.3 | Unsubscribe |
| 2.1 | Browse Home and open a video |
| 4.1 | Control playback |
| 2.8 | Use the mini player |
| 9.1 | Watch and react to shorts |
| 8.1 | Read and sort comments |
| 11.1 | Search |
| 6.2 | Let the next video play, or stop it |
| 2.2 | Refresh the feed |
| 12.6 | Go through Watch later |
| 5.3 | Share a video, channel, playlist or sound |
| 1.1 | Sign in for the first time |
| 1.2 | Watch without an account |
| 1.8 | Sign in again after the session ends |

## P1. Frequent choices and corrections

| Flow | User goal |
| --- | --- |
| 5.2 | Create a playlist |
| 10.2 | Set how much a channel notifies you |
| 2.6 | Say a video is not interesting |
| 2.7 | Stop recommending a channel |
| 8.5 | Edit or delete your comment |
| 9.3 | Skip shorts you don't like |
| 2.4 | Add a video to the queue from the feed |
| 6.1 | Manage the queue |
| 6.3 | Play a playlist |
| 12.3 | Sort, reorder and remove videos in a playlist |
| 12.4 | Manage a playlist |
| 11.6 | Look through your history |
| 3.1 | See what is new from one channel |
| 3.2 | Filter the subscriptions feed |
| 3.3 | Manage all subscriptions |
| 4.3 | Read the description and jump to a chapter |
| 4.4 | Follow the transcript |
| 4.5 | Open a link and keep the video |
| 4.6 | Change picture quality for this video |
| 4.7 | Change playback speed |
| 4.8 | Turn on captions and style them |
| 9.2 | Read a short's description |
| 10.1 | Look around a channel |
| 10.4 | Search inside a channel |
| 11.2 | Filter and sort results |
| 12.2 | Find and sort playlists |
| 15.1 | Open and tidy notifications |
| 1.3 | Switch account |
| 2.3 | Vote on a poll or open a post |
| 10.6 | Read and comment on a post |
| 7.1 | Watch a live stream and chat |

## P2. Occasional tasks and preferences

| Flow | User goal |
| --- | --- |
| 7.2 | Change the chat view |
| 7.4 | Get told when a premiere starts |
| 9.4 | Explore and use a sound |
| 4.9 | Change the audio track |
| 4.10 | Set a sleep timer |
| 9.6 | Reach the daily Shorts limit |
| 11.3 | Search by voice |
| 11.4 | Clear recent searches |
| 11.5 | Explore a hashtag |
| 11.7 | Clear watch history |
| 11.8 | Pause watch history |
| 1.4 | Add another account |
| 1.5 | Reorder accounts and change account options |
| 1.6 | Remove an account from the phone |
| 1.7 | Browse in incognito |
| 5.4 | Make a clip |
| 5.6 | Report something |
| 6.4 | Play on a TV |
| 12.1 | Create or edit your channel |
| 13.1 | Upload a video |
| 13.3 | Leave an upload and keep the draft |
| 13.4 | Create a post |
| 13.5 | Record and post a Short |
| 15.3 | Set a daily limit for Shorts |
| 15.4 | Take a break when reminded |
| 15.7 | Get help or send feedback |
| 15.2 | Allow notifications |

## P3. Specialized or provider-managed tasks

| Flow | User goal |
| --- | --- |
| 5.5 | Download a video |
| 7.3 | Send a Super Chat |
| 9.5 | Remix a short |
| 10.5 | Hide a channel from your comments |
| 10.7 | Join a channel |
| 12.5 | Build a playlist with others |
| 12.7 | Manage downloads |
| 12.8 | Delete all downloads |
| 13.2 | Set visibility or schedule a release |
| 13.6 | Go live |
| 14.1 | Check how a video is doing |
| 14.2 | Edit one of your videos |
| 14.3 | Delete a video forever |
| 15.5 | Unlink a connected app |
| 15.6 | Change the applet's language or location |

## Implementation plan

1. **Save from a card or player.** The first visit on the comparison phone showed Watch later before another private list appeared. The native app offered multiple destinations and a creation dialog. Keep the applet's picker stable while loading, show a checked state for known membership and let the viewer recover a failed check here. In SaveVideo.kt, Actions.kt and the page adapter, require the same account, list and video before each change. Use a direct playlist edit or a verified playlist selector. A generic Save button can change the wrong list. Check both adding and removing Watch later, dismissal during loading, stale cards and a second tap.
2. **Keep common corrections in the applet.** Let the viewer revisit a confirmed save from the same card or player without switching tabs. For History, use only a unique menu action specific to the selected video. Require an explicit decision and a matching reply. A duplicate or stale row must never remove a different visit.
3. **Preserve context.** Check repeated sheet openings, comments, the keyboard, Shorts and returning to the mini player. Keep the old list visible during a refresh while its owner remains verified. Verify the active video before using a delayed gesture. Compare warm returns to the same entry and record any remaining jumps.
4. **Check each change.** Run the page checks, the existing Kotlin suite and the default Dev build. Exercise the changed paths on the phone. Keep sign-in, channel creation and sensitive account choices with YouTube where the applet lacks a verified action. Record unresolved cases in the delivery checklist.
