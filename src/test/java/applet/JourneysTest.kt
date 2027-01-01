package applet

import org.junit.Assert.*
import org.junit.Test

class JourneysTest {
    @Test fun timestampsRequireTheNamedRecordingAndNoConflictingDestination() {
        val video = "AAAAAAAAAAA"
        val link = "/watch?v=$video&t=90"
        assertEquals(90.0, linkedMoment(link, video))
        assertEquals(90.0, linkedMoment(link + "s", video))
        assertEquals(0.0, linkedMoment("#0", video))
        assertEquals(90.0, linkedMoment("$link&list=one", video, "one"))
        assertNull(linkedMoment("$link&list=two", video, "one"))
        assertNull(linkedMoment("$link&lc=comment", video))
        assertNull(linkedMoment("$link&v=$video", video))
        assertNull(linkedMoment("$link&t=1", video))
        assertNull(linkedMoment(link, "BBBBBBBBBBB"))
        assertNull(linkedMoment("#5", ""))
        assertNull(linkedMoment("/watch?v=$video&t=-2", video))
        assertNull(linkedMoment("/watch?v=$video#&t=2", video))
    }

    @Test fun seekTargetsRejectAdsLiveStreamsMissingDurationsAndStaleVideos() {
        val video = "AAAAAAAAAAA"
        val now = Now(id = video, state = "paused", duration = 30.0)
        assertTrue(now.hasMoment(video, 0.0))
        assertTrue(now.hasMoment(video, 29.0))
        assertFalse(now.hasMoment(video, 30.0))
        assertFalse(now.hasMoment(video, Double.NaN))
        assertFalse(now.copy(id = "BBBBBBBBBBB").hasMoment(video, 1.0))
        assertFalse(now.copy(duration = 0.0).hasMoment(video, 1.0))
        assertFalse(now.copy(live = true).hasMoment(video, 1.0))
        assertFalse(now.copy(ad = true).hasMoment(video, 1.0))
        assertFalse(Words("Time").containsLink(2, Int.MAX_VALUE))
    }

    @Test fun inboxFiltersKeepOnlyMatchingGroupsAndRestoreHiddenRowsInOrder() {
        val today = Title("now", "Today", "")
        val week = Title("week", "This week", "")
        val upload = Alert("one", "Demo uploaded: Somebody mentioned you", "1 hour ago", "", "", "", true)
        val mention = Alert("two", "Other mentioned you in a comment", "1 day ago", "", "", "", false)
        val rows = listOf(today, upload, week, mention)
        assertEquals(listOf(week, mention), notices(rows, "Mentions", "", emptySet()))
        assertEquals(listOf(today, upload), notices(rows, "Unread", "", emptySet()))
        assertEquals(listOf(week, mention), notices(rows, "All", " OTHER ", emptySet()))
        assertEquals(listOf(week, mention), notices(rows, "All", "", setOf("one")))
        assertTrue(notices(rows, "Unread", "", setOf("one")).isEmpty())
        assertEquals(rows, notices(rows, "All", "", emptySet()))
    }

    @Test fun highlightedCommentsRequireOneExactVideoAndOneValidId() {
        val video = "AAAAAAAAAAA"
        val linked = "/watch?v=$video&lc=First.Reply"
        assertEquals("First.Reply", linkedComment(linked, video))
        assertNull(linkedComment(linked, "BBBBBBBBBBB"))
        assertNull(linkedComment("$linked&v=$video", video))
        assertNull(linkedComment("$linked&lc=second", video))
        assertNull(linkedComment("$linked/invalid", video))
        assertNull(linkedComment("/watch?v=$video#&lc=First", video))
        assertNull(linkedComment("/watch?v=$video&lc=", video))
    }

    @Test fun recoveryRequiresASettledReceiptOrEvidenceOfTheOriginalAttempt() {
        assertEquals(Outcome.UNSURE, receiptResult(null))
        assertEquals(Outcome.UNSURE, receiptResult("uncertain", ""))
        assertEquals(Outcome.UNSURE, receiptResult("dispatched", "confirmed"))
        assertEquals(Outcome.UNSURE, receiptResult("unknown", "confirmed"))
        assertEquals(Outcome.DONE, receiptResult("confirmed"))
        assertEquals(Outcome.DONE, receiptResult("uncertain", "confirmed"))
        assertEquals(Outcome.FAILED, receiptResult("uncertain", "rejected"))
        assertEquals(Outcome.FAILED, receiptResult("cancelled", "confirmed"))
        assertEquals(Outcome.FAILED, receiptResult("rejected"))
    }

    @Test fun aLocalOrderNeverFlashesSuppliedRowsOrConsumesTheTopRequestEarly() {
        val old = Comment("old", Who("Person", "", ""), Words("first"), "2 years ago", "100", "", 0, false, "", false, false)
        val recent = old.copy(key = "new", age = "1 minute ago", likes = "5")
        val source = listOf(old, recent)
        val selection = CommentSelection(RECENT_COMMENTS, moveFirst = true)
        var resets = 0
        selection.placed(1) { resets++ }
        assertEquals(0, resets)
        assertTrue(selection.rows(source).isEmpty())
        val sorted = selection.rank(source, 1)
        selection.accept(sorted, 1)
        assertEquals(listOf(recent, old), selection.rows(source))
        selection.placed(1) { resets++ }
        selection.placed(1) { resets++ }
        assertEquals(1, resets)

        val newer = recent.copy(key = "newer", age = "3 seconds ago")
        val edited = recent.copy(body = Words("updated"), canRate = false)
        val next = listOf(old, edited, newer)
        assertFalse(selection.ready(2))
        assertEquals(listOf(edited, old), selection.rows(next))
        assertSame(edited, selection.rows(next).first())
        assertEquals(listOf(edited), selection.rows(listOf(edited, newer)))
        selection.accept(selection.rank(next, 2), 2)
        selection.accept(sorted, 2)
        assertEquals(listOf(newer, edited, old), selection.rows(next))
        selection.placed(2) { resets++ }
        assertEquals(1, resets)

        // A new order or another discussion gets no rows from the previous selection.
        assertTrue(CommentSelection(LIKED_COMMENTS, moveFirst = true).rows(next).isEmpty())
        assertTrue(CommentSelection(RECENT_COMMENTS).rows(next).isEmpty())
        val site = CommentSelection(SUPPLIED, moveFirst = true)
        assertSame(next, site.rows(next))
        site.placed(2) { resets++ }
        assertEquals(2, resets)
    }

    @Test fun localCommentOrdersLeaveUnknownValuesLastAndTiesInOriginalOrder() {
        val first = Comment("first", Who("Person", "", ""), Words("a"), "2 years ago", "1.2K", "", 0, false, "", false, false)
        val second = first.copy(key = "second", age = "2 seconds ago", likes = "1,200")
        val third = first.copy(key = "third", age = "1 minute ago (edited)", likes = "1.1M")
        val unknown = first.copy(key = "unknown", age = "", likes = "Like")
        val rows = listOf(first, unknown, second, third)
        assertSame(rows, orderComments(rows, SUPPLIED))
        assertEquals(listOf(second, third, first, unknown), orderComments(rows, RECENT_COMMENTS))
        assertEquals(listOf(third, first, second, unknown), orderComments(rows, LIKED_COMMENTS))
        assertEquals(listOf(RECENT_COMMENTS, LIKED_COMMENTS), loadedOrders(rows))
        assertTrue(loadedOrders(listOf(first, unknown)).isEmpty())
        assertEquals(listOf(RECENT_COMMENTS), loadedOrders(listOf(first, second.copy(likes = "1,2"))))
    }

    @Test fun suggestionResponsesKeepTheTargetAndResourceDistinct() {
        val channel = "UC" + "C".repeat(22)
        val home = From(MAIN, "/")
        val row = Video("first", "AAAAAAAAAAA", "Demo", "", Who("Creator", "", "", channel), "", "", "", "",
            false, false, 0L, 0, false, "", "", "", acts = listOf("hide" to "Not interested", "block" to "Don't recommend this channel"))
        val hide = recommendation(row, home, "hide")!!
        assertEquals("AAAAAAAAAAA.hide", hide.target)
        val block = recommendation(row, home, "block")!!
        assertEquals("AAAAAAAAAAA.block.$channel", block.target)
        val second = recommendation(row.copy(id = "BBBBBBBBBBB"), From(PLAYER, "related:CCCCCCCCCCC"), "block")!!
        assertEquals(block.key, second.key)
        assertNotEquals(block.target, second.target)
        assertNull(recommendation(row.copy(by = row.by.copy(id = "")), home, "block"))
        assertNull(recommendation(row.copy(acts = row.acts + row.acts), home, "hide"))
        assertNull(recommendation(row, From(MAIN, "/feed/history"), "hide"))
        assertNull(recommendation(row, From(PLAYER, "related:AAAAAAAAAAA"), "block"))
        assertNull(recommendation(row, From(MAIN, "related:CCCCCCCCCCC"), "block"))
    }

    @Test fun sharingUsesTheSelectedCardAndOnlyItsOriginalPlayerWhenNeeded() {
        val watch = Sheets.Share("AAAAAAAAAAA", "Original", 75, 200)
        assertEquals("https://youtu.be/AAAAAAAAAAA?t=75", watch.link(true))
        assertEquals("https://youtu.be/AAAAAAAAAAA", watch.link(false))
        assertFalse(watch.matches("BBBBBBBBBBB"))
        val card = cardShare("BBBBBBBBBBB", "Another", "poster", false, From(MAIN, "/"))
        assertTrue(card.matches(""))
        assertTrue(card.matches(watch.videoId))
        assertEquals("poster", card.image)
        assertEquals("https://youtu.be/BBBBBBBBBBB", card.link(true))
        val short = cardShare("CCCCCCCCCCC", "Vertical", "portrait", true, From(PLAYER, "related:AAAAAAAAAAA"))
        assertTrue(short.matches(watch.videoId))
        assertFalse(short.matches("BBBBBBBBBBB"))
        assertFalse(cardShare(short.videoId, "", "", true, From(PLAYER, "/")).matches(""))
        assertFalse(short.copy(videoId = "bad?id").matches(watch.videoId))
        assertEquals("https://www.youtube.com/shorts/CCCCCCCCCCC", short.link(true))
        assertNotNull(qr(short.link(false)))
    }

    @Test fun aCancelledBackGestureDoesNotWakeTheFeed() {
        val cancelled = listOf(0f, .25f, .8f, .99f, 1f, .4f, 0f)
        assertFalse(cancelled.any(Stage.WATCH::browsing))
        assertFalse(cancelled.any(Stage.SHORTS::browsing))
        assertFalse(listOf(0f, .6f, .95f, .999f).any(Stage.MINI::browsing))
        assertTrue(Stage.MINI.browsing(1f))
        assertTrue(cancelled.all(Stage.HIDDEN::browsing))
    }

    @Test fun playlistEditsBindTheOccurrenceAndShareOnePendingResource() {
        val source = From(MAIN, "/playlist?list=PLsample")
        val first = Video("first", "AAAAAAAAAAA", "Demo", "", Who("", "", ""), "", "", "", "",
            false, false, 0L, 0, false, "", "PLsample", "entry1", acts = listOf("take" to "Remove"))
        val removeFirst = removal(first, source)!!
        val removeNext = removal(first.copy(entry = "entry2"), source)!!
        assertEquals("AAAAAAAAAAA/PLsample/entry1", removeFirst.target)
        assertNotEquals(removeFirst.target, removeNext.target)
        assertEquals(removeFirst.key, removeNext.key)
        assertNull(removal(first, source.copy(context = PLAYER)))
        assertNull(removal(first, source.copy(path = "/playlist?list=PLother")))
        assertNull(removal(first.copy(set = ""), source.copy(path = "/playlist?list=LL")))
        assertNull(removal(first.copy(entry = ""), source))
        assertNull(removal(first.copy(entry = "a".repeat(221)), source))
        assertNull(removal(first.copy(acts = emptyList()), source))
    }

    @Test fun subscriptionQuestionsStayWithTheirOrigin() {
        val header = Sheets.Subscription("UCdemo", "/channel/UCdemo", "Demo", true)
        assertFalse(header.fromPlayer)
        assertTrue(header.matches(""))
        val watch = header.copy(page = "", video = "AAAAAAAAAAA")
        assertTrue(watch.fromPlayer)
        assertTrue(watch.matches("AAAAAAAAAAA"))
        assertFalse(watch.matches("BBBBBBBBBBB"))
        assertFalse(watch.matches(""))
        assertFalse(watch.copy(video = "").matches(""))
        assertEquals("/channel/UCdemo", Sheets.Unsubscribe(header).source.page)
    }

    @Test fun playbackDraftKeepsDuplicateOccurrencesAndNeverEditsTheSource() {
        val first = Video("a", "AAAAAAAAAAA", "Demo", "", Who("", "", ""), "", "", "", "",
            false, false, 0L, 0, false, "", "PLdemo", "a", acts = listOf("take" to "Remove"))
        val rows = listOf(first, first.copy(key = "blocked", unavailable = true), first.copy(key = "b", entry = "b"),
            first.copy(key = "c", id = "CCCCCCCCCCC", entry = "c"))
        val draft = Place.Arrange(rows)
        assertTrue(draft.order.isEmpty())
        listOf("c", "blocked", "b", "a").forEach(draft::toggle)
        val initial = draft.order
        assertEquals(listOf("c", "b", "a"), initial.map { it.key })
        assertTrue(initial.all { it.set.isEmpty() && it.entry.isEmpty() && it.acts.isEmpty() })
        draft.move("c", -1)
        draft.move("missing", 1)
        draft.move("a", 1)
        assertEquals(initial, draft.order)
        draft.move("b", -1)
        draft.move("c", 1)
        assertEquals(listOf("b", "a", "c"), draft.order.map { it.key })
        draft.reviewing = true
        listOf("a", "c", "b").forEach(draft::toggle)
        assertTrue(draft.order.isEmpty())
        assertFalse(draft.reviewing)
        assertEquals(listOf("a", "blocked", "b", "c"), rows.map { it.key })
        assertEquals("PLdemo", rows.first().set)
        assertEquals(3, initial.size)
    }

    @Test fun subscriptionsExpireAtTheCutoffEvenWhenTheAgeLabelStaysTheSame() {
        val page = Place.Page("/feed/subscriptions").apply { filter = "Last 24 hours" }
        val now = 1_800_000_000_000L
        val video = Video("v", "v", "Demo", "", Who("Maker", "/channel/a", ""), "", "", "1 hour ago",
            "", false, false, 0L, 0, false, "", "", "", publishedAtMs = now - 86_399_999L)
        val rows = listOf(video, video.copy(key = "old", publishedAtMs = now - 86_400_000L),
            video.copy(key = "future", publishedAtMs = now + 10L), video.copy(key = "missing", publishedAtMs = 0),
            video.copy(key = "upcoming", upcoming = true), video.copy(key = "new", publishedAtMs = now))
        assertEquals(listOf("v", "new"), page.filtered(rows, now).map { it.key })
        assertEquals(listOf("new"), page.filtered(rows, now + 1).map { it.key })
    }

    @Test fun shelfCreatorsAreSelectableOncePerPathInFeedOrder() {
        val a = Who("Studio", "/channel/a", "")
        val b = a.copy(path = "/channel/b")
        val c = Who("Shorts", "/channel/c", "")
        val video = Video("0", "v", "Talk", "", b, "", "", "", "", false, false, 0L, 0, false, "", "", "",
            acts = listOf("later" to "Watch later"))
        val rows = listOf(Channel("a", a, "", "", true),
            Strip("one", "", "", false, listOf(video, Channel("1", a, "", "", true))),
            Strip("two", "", "", false, listOf(Strip("inner", "", "", false, listOf(video)))),
            Strip("shorts", "", "", true, listOf(ShortVideo("0", "s", "Demo", "", "", c))),
            video.copy(key = "unknown", by = b.copy(path = "")), video.copy(key = "unnamed", by = b.copy(name = "", path = "/channel/unknown")))
        assertEquals(listOf(a, b, c), subscriptionAuthors(rows))
        val page = Place.Page("/feed/subscriptions").apply { channel = b.path }
        val matches = page.filtered(rows).filterIsInstance<Video>()
        assertEquals(listOf("shelf one 0", "shelf two shelf inner 0"), matches.map { it.key })
        assertTrue(matches.all { it.acts.isEmpty() })
        page.channel = c.path
        assertEquals("s", (page.filtered(rows).single() as ShortVideo).id)
        page.channel = ""
        assertSame(rows, page.filtered(rows))
    }

    @Test fun recentSearchesKeepOneKeyPerVisiblePhrase() {
        val values = listOf("head", "rain\nsounds", "rain sounds", " ", "head", "recent-header")
        val history = recentQueries(values)
        assertEquals(listOf("head", "rain sounds", "recent-header"), history)
        assertEquals(listOf("rain sounds", "head", "recent-header"), recentQueries(listOf("rain sounds") + history))
        assertEquals(20, recentQueries(List(40) { it.toString() }).size)
    }

    @Test fun sharingUsesTheSelectedVideoAndABoundedRange() {
        assertEquals(0L, shareTime("0:00", 1))
        assertEquals(83L, shareTime("83", 100))
        assertEquals(83L, shareTime("1:23", 100))
        assertEquals(3723L, shareTime("1:02:03", 3724))
        for (bad in listOf("1:2", "1:60", "2:00", "0:01:99", "1::02", "-1", "1.5", "", "99999999999999999999"))
            assertNull(shareTime(bad, 120))
        val id = "test1234567"
        assertEquals("Chapter · " + clock(10.0) + "–" + clock(70.0) + "\nhttps://youtu.be/$id?t=10",
            passage(id, " Chapter ", 10, 60, 70))
        assertNull(passage(id, "Chapter", 10, 61, 90))
        assertNull(passage(id, "Chapter", 10, 60, 69))
        assertNull(passage(id, "Chapter", 0, 0, 20))
        assertNull(passage(id, " ", 11, 1, 20))
        assertNull(passage("bad&id=1234", "Chapter", 10, 60, 70))
    }

    @Test fun welcomeIsOnlyForAnUndecidedFirstVisit() {
        val guest = Person.GUEST
        assertEquals(State.Welcome, initialScreen(guest, false, false, false))
        assertEquals(State.Opening(guest), initialScreen(guest, false, false, true))
        assertEquals(State.Opening(guest), initialScreen(guest, false, true, false))
        assertEquals(State.Opening(guest), initialScreen(guest, true, false, false))
        val account = Person("current")
        assertEquals(State.Opening(account), initialScreen(account, true, false, false))
    }

    @Test fun creatorAndAccountLinksNeedFreshProofForTheSelectedProfile() {
        val person = Person("profile")
        val held = Held("channel", 1)
        assertTrue(accountReady(person, "ready", "channel", held))
        assertFalse(accountReady(person, "ready", "channel", null))
        assertFalse(accountReady(person, "ready", "other", held))
        assertFalse(accountReady(person, "pending", "channel", held))
        assertFalse(accountReady(person, "guest", "channel", held))
        assertFalse(accountReady(Person.GUEST, "ready", "channel", held))
        assertFalse(accountReady(person.copy(privateViewing = true), "ready", "channel", held))
    }

    @Test fun accountDestinationsKeepStudioAndGoogleOutOfMobileYouTube() {
        val sites = setOf("www.youtube.com", "studio.youtube.com", "myaccount.google.com", "takeout.google.com", "support.google.com")
        for (target in Destination.entries) {
            val address = java.net.URI(target.address)
            if (target.separate) {
                assertEquals("https", address.scheme)
                assertTrue(address.host in sites)
                assertNull(address.userInfo)
            } else {
                assertTrue(target.address.startsWith("/"))
                assertNull(address.authority)
            }
            assertNull(address.query)
            assertNull(address.fragment)
        }
        assertEquals("/feed/you", Destination.SWITCH.address)
        assertEquals("/select_site", Destination.SETTINGS.address)
        assertEquals("/feed/history/comment_history", Destination.COMMENT_HISTORY.address)
        assertEquals("https://www.youtube.com/upload", Destination.UPLOAD.address)
        assertEquals("https://www.youtube.com/livestreaming", Destination.LIVE.address)
        for (target in listOf(Destination.VIDEOS, Destination.ANALYTICS, Destination.CUSTOMIZE, Destination.COMMENTS))
            assertEquals("studio.youtube.com", java.net.URI(target.address).host)
    }

    @Test fun commentLinksKeepTheVideoAndNestedReplyTogether() {
        val video = "AAAAAAAAAAA"
        assertEquals("/watch?v=$video", commentPath(video))
        assertEquals("/watch?v=$video&lc=a_b.child-2", commentPath(video, "a_b.child-2"))
        assertNull(commentPath("$video&list=wrong", "a"))
        assertNull(commentPath(video, "other&lc=wrong"))
        assertNull(commentPath(video, "a".repeat(257)))
    }

    @Test fun aPollHasOneDiscussionDestinationOutsideIncognito() {
        val choices = listOf(Choice("First", "50%", true, ""), Choice("Second", "50%", false, ""))
        val post = Post("0", Who("Channel", "", ""), Words("Choose"), "", "", "", emptyList(),
            choices, "2", null, "3", false, "post_A-1")
        assertEquals(PostLink("View poll on YouTube", "/post/post_A-1"), post.discussion(false))
        assertEquals(PostLink("View discussion on YouTube", "/post/post_A-1"), post.copy(poll = emptyList()).discussion(false))
        assertNull(post.discussion(true))
        assertNull(post.copy(poll = emptyList()).discussion(true))
        assertNull(post.copy(id = "").discussion(false))
        assertNull(post.copy(id = "../watch?v=AAAAAAAAAAA").discussion(false))
    }

    @Test fun onlyPlayableRowsStartTheSecondBrowser() {
        val prompt = Remark("empty", "Search", "")
        val clips = Strip("shorts", "", "", true, listOf(ShortVideo("a", "a", "A", "", "")))
        assertFalse(listOf(prompt).hasMedia(true))
        assertFalse(listOf(prompt, clips).hasMedia(false))
        assertTrue(listOf(prompt, clips).hasMedia(true))
        val video = Video("v", "v", "Video", "", Who("", "", ""), "", "", "", "", false, false, 0L, 0, false, "", "", "")
        assertFalse(listOf(video.copy(unavailable = true)).hasMedia(true))
        assertTrue(listOf(Strip("videos", "", "", false, listOf(video))).hasMedia(false))
    }

    @Test fun pendingBroadcastKeepsItsScheduleWithoutUsingAnotherPlayerOrAnAd() {
        val id = "AAAAAAAAAAA"
        val scheduled = Video("row", id, "Stream", "", Who("", "", ""), "", "", "", "", false, true,
            1000L, 0, false, "", "", "")
        val idle = Now(id = id, state = "opening")
        assertEquals(Broadcast("waiting", 1000), broadcastFor(id, idle, scheduled))
        assertEquals(Broadcast("waiting", 1000), broadcastFor(id, idle.copy(broadcast = Broadcast("waiting")), scheduled))
        assertNull(broadcastFor(id, idle.copy(id = "BBBBBBBBBBB"), scheduled))
        assertNull(broadcastFor(id, idle.copy(ad = true), scheduled))
        assertNull(broadcastFor(id, idle.copy(state = "playing"), scheduled))
        val stopped = idle.copy(state = "ended", live = true, broadcast = Broadcast("live"))
        assertEquals(Broadcast("unknown"), broadcastFor(id, stopped, scheduled))
        assertEquals(Broadcast("ended"), broadcastFor(id, stopped.copy(broadcast = Broadcast("ended")), scheduled))
    }

    @Test fun scheduleExpiryDoesNotImplyThatTheBroadcastEnded() {
        val waiting = Broadcast("waiting", 1000L)
        assertTrue(broadcastLabel(waiting, 999).startsWith("Starts in"))
        assertTrue(broadcastLabel(waiting, 1000).startsWith("Scheduled start time passed"))
        assertFalse(broadcastLabel(waiting, 2000).contains("ended"))
        assertEquals("Waiting for the broadcast", broadcastLabel(Broadcast("waiting"), 2000))
        assertEquals("Live on YouTube", broadcastLabel(Broadcast("live"), 2000))
        assertEquals("Live stream ended", broadcastLabel(Broadcast("ended"), 2000))
    }

    @Test fun scheduleRequiresAFutureTimeInSecondsAndAnExactVideo() {
        val id = "AAAAAAAAAAA"
        val now = 1_800_000_000_000L
        assertEquals(now + 1000L, scheduledMillis(id, now / 1000 + 1, now))
        assertNull(scheduledMillis(id, now / 1000, now))
        assertNull(scheduledMillis(id, now / 1000 - 10, now))
        assertNull(scheduledMillis(id, now, now))
        assertNull(scheduledMillis(id, Long.MAX_VALUE, now))
        assertNull(scheduledMillis("$id&another", now / 1000 + 1, now))
    }

    @Test fun filteredPlaylistsUseTheVisibleOrderUntilReset() {
        val page = Place.Page("/playlist?list=PL-one")
        assertEquals("PL-one", page.playbackList("PL-one"))
        page.order = "Reverse"
        assertEquals("", page.playbackList("PL-one"))
        page.query = "Demo"
        page.order = "YouTube order"
        assertEquals("", page.playbackList("PL-one"))
        page.query = ""
        assertEquals("PL-one", page.playbackList("PL-one"))
        assertEquals("PL-one", playlistId("/watch?v=AAAAAAAAAAA&list=PL-one&index=1"))
        assertEquals("", playlistId("/watch?v=AAAAAAAAAAA"))
    }

    @Test fun previewRestrictionsOverrideTheNetworkChoice() {
        assertTrue(allowPreview("Always", false, false, false))
        assertTrue(allowPreview("Wi-Fi only", true, false, false))
        assertFalse(allowPreview("Wi-Fi only", false, false, false))
        assertFalse(allowPreview("Off", true, false, false))
        assertFalse(allowPreview("Always", true, true, false))
        assertFalse(allowPreview("Always", true, false, true))
    }

    @Test fun draftsStayBoundToTheirVideoAndComment() {
        val video = "AAAAAAAAAAA"
        val other = "BBBBBBBBBBB"
        val key = draftKey(video, "comment-a")
        assertEquals(key, draftKey(video, "comment-a"))
        assertNotEquals(key, draftKey(video, ""))
        assertNotEquals(key, draftKey(video, "comment-b"))
        assertNotEquals(key, draftKey(other, "comment-a"))
        assertTrue(runCatching { draftKey(video, "&v=$other") }.isFailure)
    }

    @Test fun unknownAndPrivatePlaylistsDoNotExposeSharing() {
        assertFalse(canSharePlaylist("WL", "public", true))
        assertFalse(canSharePlaylist("LL", "", true))
        assertFalse(canSharePlaylist("PLexample", "private", true))
        assertFalse(canSharePlaylist("PLexample", "", false))
        assertFalse(canSharePlaylist("PLexample&other", "public", false))
        assertTrue(canSharePlaylist("PLexample", "public", false))
    }

    @Test fun bedtimeFiresAtMostOncePerDayAndIgnoresAnUnsetTime() {
        val time = java.time.LocalDateTime.of(2026, 12, 1, 21, 30)
        assertFalse(isBedtime(time, "", ""))
        assertFalse(isBedtime(time, "21:31", ""))
        assertTrue(isBedtime(time, "21:30", ""))
        assertFalse(isBedtime(time.plusMinutes(5), "21:30", "2026-12-01"))
        assertTrue(isBedtime(time.plusDays(1), "21:30", "2026-12-01"))
    }

    @Test fun transcriptFollowsSeekAndSimultaneousCues() {
        val cues = listOf(Segment("a", 1.5, "one"), Segment("b", 2.5, "two"), Segment("c", 2.5, "three"))
        assertEquals(-1, emptyList<Segment>().currentSegment(20.0))
        assertEquals(-1, cues.currentSegment(1.0))
        assertEquals(0, cues.currentSegment(1.5))
        assertEquals(2, cues.currentSegment(2.5))
        assertEquals(2, cues.currentSegment(20.0))
        assertEquals(0, cues.currentSegment(2.4))
    }

    @Test fun separatePrivateProfileHasNoSignedInPrivileges() {
        assertTrue(Person.GUEST.guest)
        assertFalse(Person("account").guest)
        val privateGuest = Person("disposable", privateViewing = true)
        assertTrue(privateGuest.guest)
        assertNotEquals(Person.GUEST.handle, privateGuest.handle)
    }

    @Test fun explicitThemesSurviveAndUnspecifiedProfilesUseMoksha() {
        assertEquals(Theme.MOKSHA, Theme.named(null))
        assertEquals(Theme.MOKSHA, Theme.named("SYSTEM"))
        for (theme in Theme.entries) assertEquals(theme, Theme.named(theme.name))
    }

    @Test fun searchesKeepDataOutOfTheUrlStructure() {
        assertEquals("/results?search_query=one+%26+two%3F", searchPath("one & two?"))
        assertEquals("/hashtag/cats", searchPath("#cats"))
        assertEquals("/results?search_query=%23cats+and+dogs", searchPath("#cats and dogs"))
        assertEquals("/channel/A/search?query=%23cats", searchPath("#cats", "/channel/A"))
    }

    @Test fun queueSelectionPreservesDuplicateEntries() {
        val queue = mutableListOf("A", "B", "B", "C")
        queue.consumeThrough(1, "D", repeatQueue = false)
        assertEquals(listOf("B", "C"), queue)
        queue.consumeThrough(5, "B", repeatQueue = true)
        assertEquals(listOf("B", "C"), queue)
    }

    @Test fun repeatingQueueRotatesTheCurrentAndSkippedItemsInOrder() {
        val queue = mutableListOf("B", "C", "D")
        queue.consumeThrough(1, "A", repeatQueue = true)
        assertEquals(listOf("D", "A", "B"), queue)
        queue.consumeThrough(0, "C", repeatQueue = true)
        assertEquals(listOf("A", "B", "C"), queue)
    }

    @Test fun loadedResultsKeepServerOrderWhenFiltersClear() {
        val page = Place.Page("/results?search_query=example")
        val left = ShortVideo("0", "first", "Zebra", "", "")
        val right = ShortVideo("0", "second", "Apple", "", "")
        val rows = listOf(
            Strip("one", "", "", true, listOf(left)),
            Strip("two", "", "", true, listOf(right)),
            Playlist("p", "p", "Animals", "", "", emptyList(), "", false)
        )
        page.filter = "Shorts"
        page.order = "A to Z"
        val filtered = page.filtered(rows).filterIsInstance<ShortVideo>()
        assertEquals(listOf("Apple", "Zebra"), filtered.map { it.title })
        assertEquals(2, filtered.map { it.key }.distinct().size)
        page.filter = "All"
        page.order = "YouTube order"
        assertSame(rows, page.filtered(rows))
    }

    @Test fun aChannelFilterCannotPullInOtherCreators() {
        val channel = Place.Page("/feed/subscriptions")
        val creator = Who("Alice", "/channel/a", "")
        val video = Video("v", "v", "Demo", "", creator, "1:00", "", "2 hours ago", "", false, false, 0L, 40, false, "", "", "")
        val other = video.copy(key = "other", by = creator.copy(path = "/channel/b"))
        val rows = listOf(video, other, video.copy(key = "seen", seen = 100))
        channel.channel = creator.path
        channel.filter = "Continue watching"
        assertEquals(listOf(video), channel.filtered(rows))
        channel.query = "absent"
        assertTrue(channel.filtered(rows).isEmpty())
    }
}
