import assert from 'node:assert/strict';
import test from 'node:test';
import { publicationClock } from '../site/publication.ts';
import { transcriptRows, watchControls } from '../site/watch.ts';
import { audioTracks, broadcast, opened, playerControls } from '../site/player.ts';
import { comment, readPage, readWatch, readShort, unavailableChannel, searchFilters, previewFor } from '../site/normalize.ts';
import { rowControls } from '../site/rows.ts';
import { begin, carried, settled, settle, writeEvidence } from '../site/evidence.ts';

test('transcript rows normalize times and text without repeating nested segments', () => {
  const cue = { transcriptSegmentRenderer: { startMs: '1234', snippet: { runs: [{ text: 'One' }, { text: ' two' }] } } };
  const items = [cue, cue, { transcriptSegmentViewModel: { startMs: 0, text: { content: 'First' } } },
    { transcriptSegmentRenderer: { startMs: -1, snippet: 'Invalid' } },
    { transcriptSegmentRenderer: { startMs: 1, snippet: ' ' } }];
  const rows = transcriptRows({ panel: { contents: items } });
  assert.deepEqual(rows.map(row => row.data), [{ seconds: 0, words: 'First' }, { seconds: 1.234, words: 'One two' }]);
  assert.equal(new Set(rows.map(row => row.key)).size, rows.length);
  assert.deepEqual(transcriptRows({}), []);
});

test('a long transcript stays inside the list and segment limits', () => {
  const rows = transcriptRows(Array.from({ length: 2010 }, (_, startMs) => ({
    transcriptSegmentRenderer: { startMs, snippet: 'x'.repeat(1201) },
  })));
  assert.equal(rows.length, 2000);
  assert.equal(rows[0].data.words.length, 1200);
});

test('the player only offers labeled tracks it can select', () => {
  const item = { languageInfo: { id: 'a', displayName: 'Track A' } };
  const player = { getAvailableAudioTracks: () => [item, null, {}, { languageInfo: { id: 'b' } }] };
  assert.deepEqual(audioTracks(player), []);
  player.setAudioTrack = () => {};
  player.getAudioTrack = () => item;
  assert.deepEqual(audioTracks(player), [item]);
  player.getAvailableAudioTracks = () => { throw Error('unavailable'); };
  assert.deepEqual(audioTracks(player), []);
});

test('controls from a replaced video do not affect its successor', t => {
  const id = 'AAAAAAAAAAA';
  const calls = [];
  const player = { getPlayerState: () => 1, getVideoData: () => ({ video_id: 'BBBBBBBBBBB' }),
    setAudioTrack: item => calls.push(item), getAudioTrack: () => null,
    getAvailableAudioTracks: () => [{ languageInfo: { id: 'a', displayName: 'Track A' } }] };
  globalThis.location = new URL('https://example.invalid/watch?v=' + id + '#player');
  globalThis.document = { querySelector: () => player };
  t.after(() => { delete globalThis.location; delete globalThis.document; });
  assert.equal(playerControls.audioTrack({ id, track: 'a' }).done, false);
  assert.equal(watchControls.transcript({ id }).started, false);
  assert.equal(watchControls.replies({ id: 'a', video: 'BBBBBBBBBBB' }).started, false);
  assert.equal(watchControls.replies({ id: 'a&other', video: id }).started, false);
  assert.equal(watchControls.sortComments({ id, title: 'Newest' }).done, false);
  assert.deepEqual(calls, []);
});

test('a closed discussion is distinct from an open empty one', () => {
  const data = item => ({ contents: { singleColumnWatchNextResults: { results: { results: { contents: [item] } } } } });
  const closed = readWatch(data({ commentsEntryPointMessageViewModel: { messageText: 'Comments are off. Learn more.' } })).about;
  assert.equal(closed.closed, 'Comments are off.');
  assert.ok(!closed.comments);
  const open = readWatch(data({ commentsEntryPointHeaderRenderer: { commentCount: '0' } })).about;
  assert.ok(open.comments);
  assert.equal(open.commentCount, '0');
  assert.ok(!open.closed);
});

test('a missing, stale, unrelated or untyped playlist reply cannot confirm an edit', () => {
  const target = 'playlist-a';
  const submissionId = 'save-one';
  begin({ target, submissionId, attemptId: 'attempt-a', kinds: /^browse\/edit_playlist$/, mentions: [['playlistId', target]] });
  const response = { kind: 'browse/edit_playlist', sentAt: Date.now(), status: 200, asked: { playlistId: target }, body: { status: 'STATUS_SUCCEEDED' } };
  settle({ ...response, asked: { playlistId: 'playlist-b' } });
  settle({ ...response, asked: null });
  settle({ ...response, sentAt: 0 });
  settle({ ...response, status: 503 });
  assert.equal(settled(submissionId), false);
  settle(response);
  assert.equal(carried(submissionId), false);
  assert.equal(writeEvidence(null, { target: 'playlist-b', submissionId }).accepted, undefined);
  assert.equal(writeEvidence(null, { target, submissionId }).accepted, undefined);
});

test('a refused save stays refused after a late duplicate response', () => {
  const target = 'playlist-b';
  const submissionId = 'save-two';
  const action = { action: 'ACTION_ADD_VIDEO', addedVideoId: 'AAAAAAAAAAA' };
  begin({ target, submissionId, attemptId: 'attempt-b', kinds: /^browse\/edit_playlist$/,
    mentions: [['playlistId', target], ['addedVideoId', action.addedVideoId], ['action', action.action]] });
  const response = { kind: 'browse/edit_playlist', sentAt: Date.now(), status: 200, asked: { playlistId: target, actions: [action] }, body: { status: 'STATUS_FAILED' } };
  settle(response);
  settle({ ...response, body: { status: 'STATUS_SUCCEEDED' } });
  assert.equal(settled(submissionId), true);
  assert.equal(carried(submissionId), false);
});

test('search filters use only explicit, unique search destinations', () => {
  const filter = (label, url) => ({ searchFilterRenderer: { label,
    navigationEndpoint: { commandMetadata: { webCommandMetadata: { url } } } } });
  const clean = '/results?search_query=owls&sp=example';
  const group = { title: 'Duration', filters: [
    filter('Short', clean), filter('Short', clean), filter('Missing', null),
    filter('Unexpected', clean + '&other=reject'), filter('Wrong', '/watch?v=AAAAAAAAAAA'),
    filter('External', 'https://example.invalid/results?search_query=owls'),
    filter('Ambiguous', clean + '&search_query=other'),
  ] };
  assert.deepEqual(searchFilters({ searchFilterGroupRenderer: group }), [
    { title: 'Duration · Short', path: clean, selected: false },
  ]);
  assert.deepEqual(searchFilters({}), []);
});

test('history removal refuses a duplicate row without opening a menu', t => {
  const path = '/feed/history';
  globalThis.location = new URL('https://m.youtube.com' + path);
  let presses = 0;
  const row = { getClientRects: () => [1], querySelector: () => true,
    querySelectorAll: () => [{ click: () => { presses++; } }] };
  globalThis.document = { querySelectorAll: () => [row, row] };
  t.after(() => { delete globalThis.location; delete globalThis.document; });
  const result = rowControls.rowMenu({ path, id: 'AAAAAAAAAAA', act: 'forget', entry: '', text: 'Remove' });
  assert.deepEqual(result, { ready: false, twice: true });
  assert.equal(presses, 0);
});

test('feedback requires one matching response and ignores ambiguous results', () => {
  const target = 'suggestion';
  const submissionId = 'feedback-one';
  begin({ target, submissionId, attemptId: 'attempt-c', kinds: /^feedback$/, mentions: [['feedbackTokens', 'test-option']] });
  const response = { kind: 'feedback', sentAt: Date.now(), status: 200, asked: { feedbackTokens: ['test-option'] },
    body: { feedbackResponses: [{ isProcessed: true }] } };
  settle({ ...response, asked: { feedbackTokens: ['unrelated'] } });
  settle({ ...response, body: { feedbackResponses: [{ isProcessed: true }, { isProcessed: false }] } });
  assert.equal(settled(submissionId), false);
  settle(response);
  assert.equal(carried(submissionId), true);
});

test('a Home preview must be an offered animated thumbnail for the same video', () => {
  const id = 'AAAAAAAAAAA';
  const address = 'https://i.ytimg.com/an_webp/AAAAAAAAAAA/example.webp';
  const offered = url => ({ movingThumbnailRenderer: { movingThumbnailDetails: { thumbnails: [{ width: 320, url }] } } });
  assert.equal(previewFor(id, offered(address)), address);
  assert.equal(previewFor('BBBBBBBBBBB', offered(address)), '');
  assert.equal(previewFor(id, offered(address.replace('https:', 'http:'))), '');
  assert.equal(previewFor(id, offered(address.replace('i.ytimg.com', 'example.invalid'))), '');
  assert.equal(previewFor(id, offered(address.replace('.webp', '.mp4'))), '');
  assert.equal(previewFor(id, {}), '');
});

test('the same video in a different playlist requires a new player page', t => {
  const id = 'AAAAAAAAAAA';
  const path = '/watch?v=' + id;
  globalThis.location = new URL('https://example.invalid' + path + '&list=one');
  t.after(() => { delete globalThis.location; });
  assert.equal(opened(path + '&list=one', id), true);
  assert.equal(opened(path + '&list=two', id), false);
  assert.equal(opened(path, id), false);
  globalThis.location = new URL('https://example.invalid' + path);
  assert.equal(opened(path, id), true);
  assert.equal(opened('/shorts/' + id, id), false);
});

test('Short sound links come from a single YouTube source and omit tracking parameters', () => {
  const read = (...urls) => readShort({ overlay: { reelPlayerOverlayRenderer: {
    likeButton: { likeButtonRenderer: { target: { videoId: 'AAAAAAAAAAA' } } },
    links: urls.map(url => ({ webCommandMetadata: { url } })),
  } } });
  const sound = '/source/BBBBBBBBBBB/shorts';
  assert.equal(read(sound + '?example=1', sound).sound, sound);
  assert.equal(read('https://www.youtube.com' + sound).sound, sound);
  assert.equal(read('https://example.invalid' + sound).sound, '');
  assert.equal(read(sound, '/source/CCCCCCCCCCC/shorts').sound, '');
  assert.equal(read('/watch?v=BBBBBBBBBBB', '/source/other/shorts').sound, '');
  assert.equal(readShort({ overlay: { reelPlayerOverlayRenderer: {} } }), null);
});

test('shelf polls retain the post ID and both text and picture choices', () => {
  const item = { backstagePostRenderer: { postId: 'post_A-1', backstageAttachment: {
    pollRenderer: { totalVotes: '2', choices: [
      { text: 'First', selected: true },
      { text: 'Second', image: { thumbnails: [{ url: 'https://example.invalid/choice', width: 160 }] } },
    ] },
  } } };
  const result = readPage({ contents: { horizontalShelfViewModel: { items: [item, item] } } });
  const posts = result.rows[0].data.items;
  assert.equal(posts.length, 1);
  assert.equal(posts[0].id, 'post_A-1');
  assert.equal(posts[0].poll.choices[0].chosen, true);
  assert.equal(posts[0].poll.choices[1].image, 'https://example.invalid/choice');
});

test('comment verification belongs to a named author with a confirmed badge', () => {
  const icon = { iconType: 'CHECK_CIRCLE_FILLED' };
  const author = { commentId: 'parent', authorText: { simpleText: 'A' } };
  const badge = { authorCommentBadgeRenderer: { icon, iconTooltip: 'Verified' } };
  const reply = { commentId: 'parent.reply', authorText: 'B', authorIsChannelOwner: true,
    pinnedCommentBadge: { pinnedCommentBadgeRenderer: { label: 'Pinned' } },
    actionButtons: { commentActionButtonsRenderer: { creatorHeart: {} } } };
  const rows = readPage({ contents: [
    { commentThreadRenderer: { comment: { commentRenderer: { ...author, authorCommentBadge: badge } } } },
    { commentRenderer: reply },
  ] }).rows;
  assert.equal(rows[0].data.verifiedAuthor, true);
  assert.equal(rows[1].data.verifiedAuthor, undefined);
  assert.equal(rows[1].data.owner, true);
  assert.equal(rows[1].data.hearted, true);
  assert.equal(rows[1].data.pinned, 'Pinned');
  const marked = comment({ ...reply, authorCommentBadge: { metadataBadgeRenderer: { style: 'BADGE_STYLE_TYPE_VERIFIED' } } });
  assert.equal(marked.data.verifiedAuthor, true);
  assert.equal(marked.data.owner, true);
  assert.equal(comment({ ...author, authorText: ' ', authorCommentBadge: badge }).data.verifiedAuthor, undefined);
  for (const renderer of [{ icon }, { icon, iconTooltip: 'Unverified' }, { icon, tooltip: 'Member' },
    { label: 'Verified' }, { icon, label: 'Verified', style: 'BADGE_STYLE_TYPE_MEMBER' },
    { tooltip: 'CHECK_CIRCLE_FILLED' }, { style: 'BADGE_STYLE_TYPE_VERIFIED_OTHER' }]) {
    const row = comment({ ...author, authorText: 'Verified', authorCommentBadge: { authorCommentBadgeRenderer: renderer } });
    assert.equal(row.data.verifiedAuthor, undefined);
  }
});

test('a moderation delete option alone does not identify a comment as mine', () => {
  const row = iconType => comment({ commentId: 'parent.reply', actionMenu: { items: [{ icon: { iconType } }] } });
  assert.equal(row('EDIT').data.mine, true);
  assert.ok(!row('DELETE').data.mine);
  assert.equal(row('REPORT').key, 'parent.reply');
});

test('broadcast evidence is scoped to the requested video and a real end time', () => {
  const id = 'AAAAAAAAAAA', now = Date.parse('2026-12-01T12:00:00Z');
  const response = (event, details = {}) => ({
    videoDetails: { videoId: id, ...details },
    microformat: { playerMicroformatRenderer: { liveBroadcastDetails: event } },
    playabilityStatus: { status: 'LIVE_STREAM_OFFLINE', reason: 'This event has ended' },
  });
  const startTimestamp = '2026-12-01T09:00:00Z', endTimestamp = '2026-12-01T11:00:00Z';
  const read = (event, details) => broadcast(id, response(event, details), now);
  assert.deepEqual(read({ startTimestamp, endTimestamp }), { status: 'ended' });
  assert.deepEqual(read({ startTimestamp }), { status: 'waiting', startsAt: (now - 10800000) / 1000 });
  assert.equal(read({ startTimestamp, endTimestamp }, { videoId: 'BBBBBBBBBBB' }), undefined);
  assert.equal(read({ endTimestamp, isLiveNow: true }).status, 'live');
  assert.equal(read({ endTimestamp }, { isUpcoming: true }).status, 'waiting');
  for (const endTimestamp of [null, 'yesterday', '2026-12-01T12:01:00Z', '2026-12-01T08:00:00Z'])
    assert.equal(read({ startTimestamp, endTimestamp }).status, 'waiting');
  assert.equal(read({}).status, 'waiting');
  assert.equal(broadcast(id, { videoDetails: { videoId: id } }, now), undefined);
});

test('broadcast refresh reads fresh metadata without controlling playback and rejects late replies', async t => {
  const id = 'AAAAAAAAAAA';
  let active = id, ad = false, guest = true, requests = 0, deliver;
  const player = { getPlayerState: () => -1, getVideoData: () => ({ video_id: active }), classList: { contains: () => ad } };
  const response = { videoDetails: { videoId: id }, microformat: { playerMicroformatRenderer: {
    liveBroadcastDetails: { endTimestamp: '2020-10-10T12:00:00Z' },
  } } };
  const fetch = globalThis.fetch;
  globalThis.location = new URL('https://m.youtube.com/watch?v=' + id + '#player');
  globalThis.document = { querySelector: () => player };
  globalThis.window = { ytcfg: { get: key => key === 'LOGGED_IN' && !guest } };
  globalThis.fetch = () => {
    requests++;
    return new Promise(resolve => { deliver = () => resolve({ ok: true,
      text: async () => '"LOGGED_IN":false;<script>var ytInitialPlayerResponse = ' + JSON.stringify(response) + ';</script>' }); });
  };
  t.after(() => { globalThis.fetch = fetch; delete globalThis.document; delete globalThis.location; delete globalThis.window; });
  const refresh = () => playerControls.refreshBroadcast({ id });
  const first = refresh();
  deliver();
  assert.deepEqual(await first, { id, status: 'ended' });
  const second = refresh();
  active = 'BBBBBBBBBBB';
  deliver();
  assert.deepEqual(await second, {});
  active = id;
  const third = refresh();
  ad = true;
  deliver();
  assert.deepEqual(await third, {});
  assert.deepEqual(await refresh(), {});
  assert.equal(requests, 3);
  ad = false;
  const fourth = refresh();
  guest = false;
  deliver();
  assert.deepEqual(await fourth, {});
});

test('previews pause on media time and cannot control another item', t => {
  const id = 'AAAAAAAAAAA', calls = [];
  const media = Object.assign(new EventTarget(), { duration: 100, currentTime: 1, seeking: false });
  let playing = id, live = false, ad = false;
  const player = {
    getPlayerState: () => 1,
    getVideoData: () => ({ video_id: playing, isLive: live }),
    classList: { contains: () => ad },
    seekTo: at => { media.currentTime = at; calls.push(at); },
    playVideo: () => calls.push('play'),
    pauseVideo: () => calls.push('pause'),
  };
  globalThis.location = new URL('https://example.invalid/watch?v=' + id + '#player');
  globalThis.document = { querySelector: selector => selector === '#movie_player' ? player : media };
  t.after(() => { delete globalThis.location; delete globalThis.document; });
  const preview = (start = 15, end = 25) => playerControls.preview({ id, start, end }).done;
  const tick = at => { media.currentTime = at; media.dispatchEvent(new Event('timeupdate')); };
  for (const [a, b] of [[-1, 2], [4, 4], [8, 69], [99, 101], [8, NaN], [2.5, 4]]) assert.equal(preview(a, b), false);
  ad = true;
  assert.equal(preview(), false);
  ad = false;
  live = true;
  assert.equal(preview(), false);
  live = false;
  assert.equal(preview(), true);
  tick(24.95);
  assert.deepEqual(calls, [15, 'play']);
  tick(25);
  tick(30);
  assert.deepEqual(calls, [15, 'play', 'pause']);
  calls.length = 0;
  assert.equal(preview(), true);
  assert.equal(preview(3, 63), true);
  tick(25);
  playing = 'BBBBBBBBBBB';
  tick(63);
  assert.equal(preview(), false);
  playing = id;
  tick(64);
  assert.deepEqual(calls, [15, 'play', 3, 'play']);
  assert.equal(preview(), true);
  ad = true;
  tick(26);
  assert.equal(calls.at(-1), 'play');
});

test('relative subscription ages match the page locale and exclude a full day', () => {
  const now = Date.parse('2026-12-20T12:00:00Z');
  for (const [language, label, seconds] of [
    ['en', 'Streamed 23 hours ago', 82800], ['en', 'Premiered 1439 minutes ago', 86340],
    ['en', '86399 seconds ago', 86399], ['es', 'hace 4 horas', 14400], ['de', 'vor 7 Minuten', 420],
    ['fr', 'il y a 1\u00a0heure', 3600], ['hi', '२ घंटे पहले', 7200],
    ['ar', 'قبل ٣ ساعات', 10800], ['ar', 'قبل ساعتين', 7200], ['ja', '2 時間前', 7200],
  ]) assert.equal(publicationClock(now, language)({}, label), now - seconds * 1000, label);
  const read = publicationClock(now, 'en');
  for (const label of ['24 hours ago', '48 hours ago', '1440 minutes ago', '86400 seconds ago', 'yesterday',
    'in 2 hours', '1 hour ago · 2 views', '3 views', '1 day ago', ''])
    assert.equal(read({}, label), undefined, label);
  assert.equal(publicationClock(now, 'es')({}, 'hace 24 horas'), undefined);
  assert.equal(publicationClock(now, 'invalid_locale')({}, '2 días'), undefined);
});

test('publication evidence overrides stale labels and never uses a scheduled start', () => {
  const now = Date.parse('2026-12-20T12:00:00Z');
  const read = publicationClock(now, 'en');
  assert.equal(read({ publishedAt: '2026-12-19T17:30:00.001+05:30' }, '2 days ago'), now - 86399999);
  assert.equal(read({ publishedTimeSeconds: (now - 1000) / 1000 }, ''), now - 1000);
  assert.equal(read({ publishedTimeMs: now }, 'yesterday'), now);
  assert.equal(read({ publishDate: '2026-12-19T12:00:00Z' }, '1 hour ago'), undefined);
  assert.equal(read({ publishDate: '2026-12-12' }, '1 minute ago'), undefined);
  assert.equal(read({ publishedAt: now + 1 }, '1 second ago'), undefined);
  assert.equal(read({ upcomingEventData: { startTime: now / 1000 } }, '1 hour ago'), undefined);
  assert.equal(read({ publishedAt: '2026-02-31T12:00:00Z' }, ''), undefined);
  const local = new Date(2026, 11, 20, 18).getTime();
  const dates = publicationClock(local, 'en');
  assert.equal(dates({ publishDate: '2026-12-20' }, ''), new Date(2026, 11, 20).getTime());
  assert.equal(dates({ publishDate: '2026-12-19' }, ''), undefined);
  assert.equal(dates({ publishDate: '2026-12-19' }, '23 hours ago'), local - 23 * 3600000);
});

test('a compact channel identity survives a missing header and a play-all link', () => {
  const channelMetadataRenderer = { externalId: 'UCdemo', title: 'Demo', vanityChannelUrl: '/@demo' };
  const metadata = { channelMetadataRenderer };
  const plain = readPage({ metadata });
  assert.deepEqual(plain.head, { kind: 'channel', id: 'UCdemo', title: 'Demo' });
  assert.deepEqual(plain.rows, []);
  const header = { pageHeaderViewModel: { actions: [{ watchEndpoint: { playlistId: 'PLdemo' } }] } };
  assert.equal(readPage({ header, metadata }).head.kind, 'channel');
  assert.equal(readPage({ header, metadata }).head.path, '/@demo');
  const malformed = { channelMetadataRenderer: { ...channelMetadataRenderer, vanityChannelUrl: 'https://[' } };
  assert.equal(readPage({ header, metadata: malformed }).head.id, 'UCdemo');
  assert.equal(readPage({ header }).head.kind, 'playlist');
  assert.equal(readPage({ metadata: { channelMetadataRenderer: {} } }).head, null);
});

test('only direct missing channel pages or explicit channel errors offer recovery', () => {
  const error = { alerts: [{ alertRenderer: { type: 'ERROR', text: 'This channel does not exist.' } }] };
  for (const path of ['/@demo', '/channel/UCdemo/videos', '/user/demo?view=2', '/c/demo/']) {
    for (const status of [404, 410, 200]) {
      const page = unavailableChannel(path, status, error);
      assert.equal(page.head.kind, 'missingChannel');
      assert.equal(page.more, false);
      assert.deepEqual(page.rows, []);
    }
    for (const status of [403, 429, 503]) assert.equal(unavailableChannel(path, status, error), null);
    assert.equal(unavailableChannel(path, 200, {}), null);
    assert.equal(unavailableChannel(path, 200, { ...error, metadata: { channelMetadataRenderer: { title: 'Demo' } } }), null);
    assert.equal(unavailableChannel(path, 200, { alerts: [{ alertRenderer: { type: 'ERROR', text: 'Try again' } }] }), null);
  }
  for (const path of ['/watch?v=AAAAAAAAAAA', '/feed/channels', '/@demo/search', '/channel/', '/playlist?list=PLdemo'])
    assert.equal(unavailableChannel(path, 404), null);
});

test('subscription shelves and continuations carry dates and explicit Short bylines', () => {
  const at = Date.now() - 60000;
  const item = { videoRenderer: { videoId: 'AAAAAAAAAAA', publishedAt: at } };
  const bylineText = { runs: [{ text: 'Maker', navigationEndpoint: { browseEndpoint: { browseId: 'UCABC' } } }] };
  const page = { contents: { horizontalShelfViewModel: { items: [item, { reelItemRenderer: { videoId: 'BBBBBBBBBBB', bylineText } }] } } };
  const [video, short] = readPage(page, '/feed/subscriptions').rows[0].data.items;
  assert.equal(video.publishedAtMs, at);
  assert.equal(short.by, 'Maker');
  assert.equal(short.channel, 'UCABC');
  assert.equal(readPage(page, '/').rows[0].data.items[0].publishedAtMs, undefined);
  const lockup = { lockupViewModel: { contentId: 'CCCCCCCCCCC', metadata: { lockupMetadataViewModel: {} }, publishedAt: at } };
  const more = { onResponseReceivedActions: [{ appendContinuationItemsAction: { continuationItems: [lockup] } }] };
  assert.equal(readPage(more, '/feed/subscriptions').rows[0].data.publishedAtMs, at);
});
