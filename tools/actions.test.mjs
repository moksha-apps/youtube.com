import assert from 'node:assert/strict';
import test from 'node:test';
import { readPage, readWatch } from '../site/normalize.ts';
import { commandControls, commands } from '../site/commands.ts';
import { account } from '../site/identity.ts';
import { rich } from '../site/values.ts';
import { validInbox } from '../site/browse.ts';
import { commentTools, onScreen, posted, threadOf, voteTarget, watchControls, watched } from '../site/watch.ts';
import { replies } from '../site/store.ts';
import { membership } from '../site/fresh.ts';
import { begin, settle, writeEvidence } from '../site/evidence.ts';

test('only explicit in-range timestamp links survive truncation and malformed ranges', () => {
  const watchEndpoint = { videoId: 'AAAAAAAAAAA', startTimeSeconds: 0 };
  const onTap = { innertubeCommand: { watchEndpoint } };
  const commandRuns = [[0, 4], [4, 1], [-1, 1], [0, -3], [0, 0], [0.4, 3], [1, 9999999999]]
    .map(([startIndex, length]) => ({ startIndex, length, onTap }));
  assert.deepEqual(rich({ content: '0:00 ', commandRuns }, 4), { text: '0:00', links: [[0, 4, '/watch?v=AAAAAAAAAAA&t=0']] });
  watchEndpoint.startTimeSeconds = '90';
  assert.deepEqual(rich({ runs: [{ text: '1:30', navigationEndpoint: onTap }] }).links, [[0, 4, '/watch?v=AAAAAAAAAAA&t=90']]);
  watchEndpoint.startTimeSeconds = -1;
  assert.deepEqual(rich({ content: '0:00', commandRuns }).links, [[0, 4, '/watch?v=AAAAAAAAAAA']]);
});

test('chapters require a supplied position and cannot point at a different video', () => {
  const video = 'AAAAAAAAAAA';
  const chapter = (startTimeSeconds, videoId = video) => ({ macroMarkersListItemRenderer: {
    title: 'Chapter', onTap: { watchEndpoint: { videoId, startTimeSeconds } },
  } });
  const page = readWatch({
    contents: { singleColumnWatchNextResults: {} },
    engagementPanels: [{ engagementPanelSectionListRenderer: { chapters: [
      chapter(), chapter('90', 'BBBBBBBBBBB'), chapter(0), chapter(-100), chapter(300), chapter('300'),
    ] } }],
  }, video);
  assert.deepEqual(page.about.chapters.map(item => item.at), [0, 300]);
});

const channel = 'UC' + 'A'.repeat(22);
const other = 'UC' + 'B'.repeat(22);

test('the channel row distinguishes unsubscribed, missing and conflicting buttons', () => {
  const row = button => readPage({ contents: { channelRenderer: {
    channelId: channel, title: 'Demo', subscribeButton: { subscribeButtonRenderer: button },
  } } }).rows[0].data;
  assert.equal(row({ subscribed: false }).state, 'off');
  assert.equal(row({ subscribed: true }).state, 'on');
  assert.equal(row({ channelId: other, subscribed: false }).state, undefined);
  assert.equal(row({}).state, undefined);
});

test('a channel subscription needs one consistent state for that channel', () => {
  const head = (button, ...states) => readPage({
    metadata: { channelMetadataRenderer: { externalId: channel } },
    header: { pageHeaderViewModel: { actions: [{ subscribeButtonViewModel: button }] } },
    frameworkUpdates: states.map(subscriptionStateEntity => ({ subscriptionStateEntity })),
  }).head;
  const button = { channelId: channel, stateEntityStoreKey: 'target' };
  const sub = { key: 'target', subscribed: true };
  assert.equal(head(button, sub, { key: 'another', subscribed: false }).state, 'on');
  assert.equal(head({ ...button, subscribed: false }).state, 'off');
  assert.equal(head(button, sub, { ...sub, subscribed: false }).state, undefined);
  assert.equal(head({ ...button, channelId: other }, sub).state, undefined);
});

test('only supplied counts can follow a confirmed rating', () => {
  const metadata = { videoSubtitleViewModel: {
    likeStatusEntity: { likeStatus: 'LIKE' },
    likeCountIfLiked: { likeCount: '2K' }, likeCountIfIndifferent: { likeCount: '1.9K' },
  } };
  const page = readWatch({ contents: { singleColumnWatchNextResults: {
    results: { results: { contents: [{ videoMetadataViewModel: metadata }] } },
  } } });
  assert.equal(page.about.likes, '2K');
  assert.equal(page.about.likedCount, '2K');
  assert.equal(page.about.neutralCount, '1.9K');
});

function page(t, path) {
  globalThis.location = new URL('https://m.youtube.com' + path);
  globalThis.window = { ytcfg: { get: key => key === 'LOGGED_IN' ? true : '11111||' } };
  globalThis.getComputedStyle = () => ({ visibility: 'visible' });
  t.after(() => {
    delete globalThis.location;
    delete globalThis.window;
    delete globalThis.getComputedStyle;
    delete globalThis.document;
  });
  return account();
}

const item = (props = {}) => ({
  isConnected: true, closest: () => null, contains: () => false, setAttribute() {}, getAttribute: () => null,
  getBoundingClientRect: () => ({ width: 80, height: 40 }), querySelectorAll: () => [], ...props,
});

test('unsubscribe on a channel binds the channel header, route and owner before asking YouTube', t => {
  const path = '/channel/' + channel;
  const owner = page(t, path);
  const call = { owner, effect: 'subscribed', target: channel, id: channel, page: path,
    video: '', now: 'true', to: 'false', submissionId: 'unsubscribe', attemptId: 'one' };
  const button = item({ textContent: 'Subscribed' });
  const data = { channelId: channel, unsubscribeEndpoint: { channelIds: [channel] }, subscribed: true };
  const model = item({ data, querySelectorAll: () => [button] });
  const head = item({ querySelectorAll: () => [model] });
  globalThis.document = { querySelectorAll: selector => selector.includes('page-header') ? [head] : [] };
  assert.equal(commandControls.readyChange(call).ready, true);
  const command = commands.setFollowing(null, call);
  assert.equal(command.steps.length, 2);
  assert.equal(command.guard(item(), 0), false);
  assert.equal(command.guard(button, 0), true);
  data.unsubscribeEndpoint.channelIds = [other];
  assert.equal(command.guard(button, 0), false);
  data.unsubscribeEndpoint.channelIds = [channel];
  location.pathname = '/channel/' + other;
  assert.equal(command.guard(button, 0), false);
  location.pathname = path;
  window.ytcfg.get = () => false;
  assert.equal(command.guard(button, 0), false);
  assert.equal(commandControls.readyChange({ ...call, owner: 'guest' }).ready, false);
});

const video = 'AAAAAAAAAAA';
const second = 'BBBBBBBBBBB';
const list = 'PLsample';
const occurrence = (videoId, setVideoId) => ({ playlistVideoRenderer: { videoId, setVideoId } });
const playlist = (contents, details = {}) => ({
  header: { playlistHeaderRenderer: { playlistId: list, isEditable: true } },
  contents: { playlistVideoListRenderer: { contents, isEditable: true, ...details } },
});

test('evidence for removing one copy excludes suggestions and requires the complete correct playlist', () => {
  const page = playlist([occurrence(video, 'first'), occurrence(video, 'again')]);
  assert.equal(membership(page, list, video).selected, true);
  assert.equal(membership(page, list, video).entry, undefined);
  assert.equal(membership(page, list, video, 'first').removed, false);
  const one = playlist([occurrence(video, 'again')]);
  one.contents.suggestion = occurrence(video, 'first');
  assert.equal(membership(one, list, video, 'first').removed, true);
  assert.equal(membership(one, list, video).entry, 'again');
  assert.equal(membership(one, list, second).selected, false);
  assert.deepEqual(membership(one, 'PLwrong', video), {});
  assert.deepEqual(membership(playlist([], { playlistId: 'PLwrong' }), list, video), {});
  for (const partial of [
    playlist([occurrence(video, 'again'), { continuationItemRenderer: {} }]),
    playlist([], { continuations: [{}] }),
    playlist([occurrence(video, 'again')], { isEditable: false }),
    playlist([occurrence(video, 'again'), occurrence(video, 'again')]),
    playlist([occurrence(video)]),
  ]) {
    assert.equal(membership(partial, list, second).selected, undefined);
    assert.equal(membership(partial, list, video, 'first').removed, false);
    assert.equal(membership(partial, list, video).entry, undefined);
  }
});

test('the live playlist row and menu must identify the same occurrence and list', t => {
  const path = '/playlist?list=' + list;
  const owner = page(t, path);
  const button = item();
  const action = { action: 'ACTION_REMOVE_VIDEO', setVideoId: 'first' };
  const endpoint = { playlistId: list, actions: [action] };
  const menu = item({
    data: { playlistEditEndpoint: endpoint }, matches: css => css.includes('ytm-menu-service-item-renderer'),
    querySelectorAll: () => [button],
  });
  const original = item({ data: { videoId: video, setVideoId: 'first' } });
  const rows = [original, item({ data: { videoId: video, setVideoId: 'again' } })];
  globalThis.document = { querySelectorAll: selector => selector === 'ytm-playlist-video-renderer' ? rows : [menu] };
  const call = { effect: 'playlist', owner, page: path, id: video, list, entry: 'first', target: video + '/' + list + '/first',
    now: 'true', to: 'false', submissionId: 'remove', attemptId: 'one' };
  const plan = commands.setRow(null, call);
  assert.equal(plan.steps.length, 1);
  assert.equal(commandControls.readyChange(call).ready, true);
  endpoint.playlistId = 'PLwrong';
  assert.equal(plan.guard(button, 0), false);
  endpoint.playlistId = list;
  action.setVideoId = 'again';
  assert.equal(plan.guard(button, 0), false);
  action.setVideoId = 'first';
  rows.push(original);
  assert.equal(plan.guard(button, 0), false);
  rows.pop();
  assert.equal(commandControls.readyChange(call).ready, true);
  original.data.videoId = second;
  assert.equal(plan.guard(button, 0), false);
  assert.throws(() => commands.setRow(null, { ...call, target: 'other' }));
  original.data.videoId = video;
  assert.equal(plan.guard(button, 0), true);
  assert.equal(plan.until(), false);
  settle(editReply(endpoint));
  assert.equal(plan.until(), true);
  const review = { owner, id: call.submissionId, attempt: call.attemptId, target: call.target };
  assert.deepEqual(commandControls.previous(review), { status: 'confirmed' });
  assert.deepEqual(commandControls.previous({ ...review, attempt: 'another' }), {});
  assert.deepEqual(commandControls.previous({ ...review, owner: 'other' }), {});
});

test('saving a playlist requires its own header, direction and playlist endpoint', t => {
  const path = '/playlist?list=' + list;
  const owner = page(t, path);
  const button = item({ getAttribute: name => name === 'aria-pressed' ? 'false' : null });
  const data = {
    defaultButtonViewModel: { iconName: 'ADD_TO_LIBRARY' },
    likeEndpoint: { target: { playlistId: list } },
  };
  const model = item({ data, querySelectorAll: () => [button] });
  const head = item({ data: { watchEndpoint: { playlistId: list } }, querySelectorAll: () => [model] });
  globalThis.document = { querySelectorAll: () => [head] };
  const call = { effect: 'kept', id: list, page: path, owner, target: list, now: 'false', to: 'true' };
  assert.equal(commandControls.readyChange(call).ready, true);
  assert.equal(commandControls.readyChange({ ...call, now: 'true', to: 'false' }).ready, false);
  head.data.watchEndpoint.playlistId = 'PLwrong';
  assert.equal(commandControls.readyChange(call).ready, false);
  head.data.watchEndpoint.playlistId = list;
  data.likeEndpoint.target.videoId = video;
  assert.equal(commandControls.readyChange(call).ready, false);
  delete data.likeEndpoint.target.videoId;
  data.likeEndpoint.target.playlistId = 'PLwrong';
  assert.equal(commandControls.readyChange(call).ready, false);
});

const removal = { action: 'ACTION_REMOVE_VIDEO', setVideoId: 'first' };
const editQuestion = { playlistId: list, actions: [removal] };
const removeMentions = [['playlistId', list], ['setVideoId', removal.setVideoId], ['action', removal.action]];
const editReply = (asked = editQuestion, body = { status: 'STATUS_SUCCEEDED', responseContext: {} }) =>
  ({ kind: 'browse/edit_playlist', status: 200, asked, body, sentAt: Date.now() });

test('one exact successful removal settles a paged playlist without a membership read', async () => {
  const partial = playlist([occurrence(video, 'again'), { continuationItemRenderer: {} }]);
  assert.equal(membership(partial, list, video, 'first').removed, false);
  const attempt = { submissionId: 'paged-remove', target: video + '/' + list + '/first', attemptId: 'specific' };
  let reads = 0;
  begin({ ...attempt, kinds: /^browse\/edit_playlist$/, mentions: removeMentions,
    check: async () => { reads++; return membership(partial, list, video, 'first').removed; } });
  settle(editReply());
  const evidence = writeEvidence(null, attempt);
  assert.equal(evidence.accepted, true);
  assert.equal(evidence.attemptId, attempt.attemptId);
  assert.equal(writeEvidence(null, { ...attempt, target: video + '/' + list + '/again' }).accepted, undefined);
  await new Promise(resolve => setTimeout(resolve, 650));
  assert.equal(reads, 0);
});

test('a playlist success cannot borrow the action, occurrence or list from another edit', () => {
  const attempt = { submissionId: 'strict-remove', target: video + '/' + list + '/first', attemptId: 'strict' };
  begin({ ...attempt, kinds: /^browse\/edit_playlist$/, mentions: removeMentions });
  for (const asked of [
    null, {}, { playlistId: list }, { actions: [removal] },
    { playlistId: 'PLwrong', actions: [removal] },
    { playlistId: list, actions: [] },
    { playlistId: list, actions: [removal, removal] },
    { playlistId: list, actions: [{ setVideoId: 'first' }] },
    { playlistId: list, actions: [{ action: 'ACTION_ADD_VIDEO', setVideoId: 'first' }] },
    { playlistId: list, actions: [{ ...removal, setVideoId: 'again' }] },
    { playlistId: list, actions: [{ ...removal, addedVideoId: video }] },
    { playlistId: list, actions: [{ ...removal, playlistId: 'PLwrong' }] },
    { playlistId: list, actions: [{ nested: removal }] },
  ]) {
    settle(editReply(asked));
    assert.equal(writeEvidence(null, attempt).accepted, undefined);
  }
  for (const answer of [
    { ...editReply(), sentAt: 0 }, { ...editReply(), sentAt: undefined }, { ...editReply(), status: 503 },
    { ...editReply(), kind: 'other' }, editReply(editQuestion, null),
    editReply(editQuestion, {}), editReply(editQuestion, { status: 'OTHER' }),
  ]) {
    settle(answer);
    assert.equal(writeEvidence(null, attempt).accepted, undefined);
  }
  settle(editReply(editQuestion, { status: 'STATUS_FAILED' }));
  settle(editReply());
  assert.equal(writeEvidence(null, attempt).accepted, false);
});

test('the pending command must also identify exactly one operation, list and entry', () => {
  const weak = [
    [], removeMentions.slice(0, 1), removeMentions.slice(1), removeMentions.slice(0, 2),
    [removeMentions[0], removeMentions[2]], [...removeMentions, removeMentions[0]],
    [removeMentions[0], removeMentions[2], removeMentions[2]],
  ];
  for (const [index, mentions] of weak.entries()) {
    const attempt = { submissionId: 'weak-' + index, target: 'same', attemptId: 'weak' };
    begin({ ...attempt, kinds: /^browse\/edit_playlist$/, mentions });
    settle(editReply());
    assert.equal(writeEvidence(null, attempt).accepted, undefined);
  }
});

test('a missing removal status can still be confirmed by a complete list with another copy', async () => {
  const attempt = { submissionId: 'complete-list', target: video + '/' + list + '/first', attemptId: 'read-again' };
  const full = playlist([occurrence(video, 'again')]);
  begin({ ...attempt, kinds: /^browse\/edit_playlist$/, mentions: removeMentions,
    check: async () => membership(full, list, video, 'first').removed });
  settle(editReply(editQuestion, { responseContext: {} }));
  assert.equal(writeEvidence(null, attempt).accepted, undefined);
  await new Promise(resolve => setTimeout(resolve, 10));
  assert.equal(writeEvidence(null, attempt).accepted, true);
});

test('a successful add still waits for fresh membership of the named video', async () => {
  const attempt = { submissionId: 'add-read', target: video, attemptId: 'new-item' };
  let reads = 0;
  const edit = { action: 'ACTION_ADD_VIDEO', addedVideoId: video };
  begin({ ...attempt, kinds: /^browse\/edit_playlist$/, mentions: [['playlistId', list], ['addedVideoId', video], ['action', edit.action]],
    check: async () => { reads++; return membership(playlist([occurrence(video, 'new')]), list, video).selected; } });
  settle(editReply({ playlistId: list, actions: [edit] }));
  assert.equal(writeEvidence(null, attempt).accepted, undefined);
  await new Promise(resolve => setTimeout(resolve, 10));
  assert.equal(reads, 1);
  assert.equal(writeEvidence(null, attempt).accepted, true);
});

test('a failed edit beats a delayed membership check and ignores unrelated edits in a batch', async () => {
  let release;
  let started;
  const pending = new Promise(resolve => { release = resolve; });
  const checking = new Promise(resolve => { started = resolve; });
  const attempt = { submissionId: 'late-read', target: video + '/' + list + '/entry', attemptId: 'late' };
  begin({ ...attempt, kinds: /^browse\/edit_playlist$/, mentions: [['playlistId', list], ['setVideoId', 'entry'], ['action', 'ACTION_REMOVE_VIDEO']],
    check: () => { started(); return pending; } });
  const edit = { action: 'ACTION_REMOVE_VIDEO', setVideoId: 'entry' };
  const answer = { kind: 'browse/edit_playlist', status: 200, asked: { playlistId: list, actions: [edit] },
    sentAt: Date.now(), body: { responseContext: {} } };
  settle({ ...answer, asked: { playlistId: list, actions: [edit, edit] }, body: { status: 'STATUS_FAILED' } });
  assert.equal(writeEvidence(null, attempt).accepted, undefined);
  settle(answer);
  await checking;
  settle({ ...answer, body: { status: 'STATUS_FAILED' } });
  release(true);
  await pending;
  assert.equal(writeEvidence(null, attempt).accepted, false);
});

const feedbackItem = (name, iconType, feedbackToken) => ({
  text: { simpleText: name }, icon: { iconType }, serviceEndpoint: { feedbackEndpoint: { feedbackToken } },
});

function recommendation(t, effect = 'hide') {
  const owner = page(t, '/');
  const call = { owner, effect, target: effect === 'hide' ? video + '.hide' : video + '.block.' + channel,
    id: video, page: '/', list: '', entry: '', channel: effect === 'block' ? channel : '', video: '',
    now: 'offered', to: 'sent', submissionId: 'suggestion-' + effect, attemptId: 'one' };
  const data = effect === 'hide' ? feedbackItem('Not interested', 'HIDE', 'expected')
    : feedbackItem("Don’t recommend this channel", 'REMOVE', 'expected');
  const row = item({ matches: () => false, data: { videoId: video,
    shortBylineText: { runs: [{ navigationEndpoint: { browseEndpoint: { browseId: channel } } }] },
    menu: { menuRenderer: { items: [{ menuServiceItemRenderer: data }] } } } });
  const button = item({ textContent: data.text.simpleText });
  const menu = item({ data: structuredClone(data), matches: () => false, querySelectorAll: () => [button] });
  const rows = [row];
  const choices = [menu];
  globalThis.document = { querySelectorAll: selector => selector.includes('video-renderer') ? rows : choices };
  return { call, data, row, button, menu, rows, choices };
}

test('a recommendation needs the exact visible menu, direction, row and one-time command', t => {
  const { call, data, row, button, menu, rows, choices } = recommendation(t);
  assert.equal(commandControls.readyChange(call).ready, true);
  assert.throws(() => commands.setRow(null, call));
  assert.throws(() => commands.sendRelatedRecommendation(null, call));
  assert.throws(() => commands.sendRecommendation(null, { ...call, target: video }));
  const plan = commands.sendRecommendation(null, call);
  assert.equal(plan.steps.length, 1);
  const ready = () => commandControls.readyChange(call).ready;
  rows.push(row);
  assert.equal(ready(), false);
  rows.pop();
  rows.push({ ...row, data: { ...row.data, videoId: second } });
  assert.equal(ready(), false);
  rows.pop();
  choices.push(menu);
  assert.equal(ready(), false);
  choices.pop();
  data.icon.iconType = 'REMOVE';
  assert.equal(ready(), false);
  data.icon.iconType = 'HIDE';
  button.textContent = "Don't recommend this channel";
  assert.equal(ready(), false);
  button.textContent = 'Not interested';
  menu.data.serviceEndpoint.feedbackEndpoint.feedbackToken = 'changed';
  assert.equal(ready(), false);
  data.serviceEndpoint.feedbackEndpoint.feedbackToken = 'changed';
  assert.equal(ready(), true);
  assert.equal(plan.guard(button, 0), false, 'changed between planning and input');
  location.pathname = '/feed/history';
  assert.equal(ready(), false);
  assert.equal(commandControls.readyChange({ ...call, page: '/feed/history' }).ready, false);
});

test('channel feedback is bound to the author and a single matching server receipt', t => {
  const { call, row, button } = recommendation(t, 'block');
  assert.equal(commandControls.readyChange({ ...call, channel: other }).ready, false);
  const plan = commands.sendRecommendation(null, call);
  const author = row.data.shortBylineText.runs[0].navigationEndpoint.browseEndpoint;
  author.browseId = other;
  assert.equal(plan.guard(button, 0), false);
  author.browseId = channel;
  assert.equal(plan.guard(button, 0), true);
  const answer = { kind: 'feedback', sentAt: Date.now(), status: 200, asked: { feedbackTokens: ['expected'] },
    body: { feedbackResponses: [{ isProcessed: true }] } };
  settle({ ...answer, asked: { feedbackTokens: ['different'], nested: answer.asked } });
  settle({ ...answer, asked: { feedbackTokens: ['expected', 'different'] } });
  settle({ ...answer, body: { feedbackResponses: [null] } });
  assert.equal(writeEvidence(null, call).accepted, undefined);
  settle(answer);
  assert.equal(writeEvidence(null, call).accepted, true);
});

test('only qualified actions leave the recommendation model, without their values', () => {
  const item = feedbackItem('Not interested', 'NOT_INTERESTED', 'private-option');
  const read = () => readPage({ contents: { compactVideoRenderer: {
    videoId: video, title: { simpleText: 'Demo' }, menu: { menuRenderer: { items: [{ menuServiceItemRenderer: item }] } },
  } } }).rows[0].data;
  assert.deepEqual(read().acts, [['hide', 'Not interested']]);
  assert.equal(JSON.stringify(read()).includes('private-option'), false);
  item.serviceEndpoint.feedbackEndpoint.feedbackToken = '';
  assert.deepEqual(read().acts ?? [], []);
  item.serviceEndpoint.feedbackEndpoint.feedbackToken = 'private-option';
  item.text.simpleText = 'Hide';
  assert.deepEqual(read().acts ?? [], []);
});

test('a related response belongs only to its current watch page and a refusal stays a refusal', t => {
  const { call, button } = recommendation(t);
  call.page = 'related:' + second;
  call.video = second;
  call.submissionId += '-related';
  location.pathname = '/watch';
  location.search = '?v=' + second;
  const plan = commands.sendRelatedRecommendation(null, call);
  assert.throws(() => commands.sendRecommendation(null, call));
  location.search = '?v=' + video;
  assert.equal(plan.guard(button, 0), false);
  location.pathname = '/shorts/' + second;
  assert.equal(plan.guard(button, 0), false);
  location.pathname = '/watch';
  location.search = '?v=' + second;
  assert.equal(plan.guard(button, 0), true);
  const reply = processed => ({ kind: 'feedback', sentAt: Date.now(), status: 200, asked: { feedbackTokens: ['expected'] },
    body: { feedbackResponses: [{ isProcessed: processed }] } });
  settle(reply(false));
  settle(reply(true));
  assert.equal(writeEvidence(null, call).accepted, false);
});

test('opening a comment draft reads channel setup and the unambiguous sort chips without pressing them', t => {
  page(t, '/watch?v=AAAAAAAAAAA#player');
  const taps = [];
  const chip = (textContent, on = false) => item({ textContent, click: () => taps.push(textContent),
    getAttribute: name => name === 'aria-pressed' ? String(on) : null });
  const choices = [chip('Top', true), chip('Newest first'), chip('Reply'), chip('Report')];
  const header = item({ data: { createRenderer: { command: { prepareAccountEndpoint: {} } } }, querySelectorAll: () => choices });
  assert.deepEqual(commentTools(header), { needsChannel: true,
    sorts: [{ title: 'Top', on: true }, { title: 'Newest first', on: false }] });
  delete header.data.createRenderer;
  assert.equal(commentTools(header).needsChannel, false);
  assert.equal(commentTools(header, item({ data: { channelCreationFormEndpoint: {} } })).needsChannel, true);
  choices.push(chip('TOP'));
  assert.deepEqual(commentTools(header).sorts, []);
  assert.deepEqual(taps, []);
});

test('a confirmed first reply opens only the matching discussion and is deduplicated', t => {
  const video = 'AAAAAAAAAAA', path = '/watch?v=' + video + '#player';
  page(t, path);
  const model = commentId => ({ commentId, authorText: 'Demo', contentText: { simpleText: 'Message' } });
  const row = commentId => item({ data: { comment: { commentRenderer: model(commentId) } }, querySelector: () => null });
  const rows = [row('wrong'), row('parent')];
  const metadata = item({ data: { videoId: video } });
  const header = item({ querySelectorAll: () => [] });
  globalThis.document = {
    querySelector: selector => selector === '#movie_player' ? { getVideoData: () => ({ video_id: video }) } : null,
    querySelectorAll: selector => selector.includes('metadata-section') ? [metadata] : selector.includes('comment-thread') ? rows :
      selector.includes('comments-header') ? [header] : [],
  };
  watched({ path, kind: 'next', sentAt: 1, body: { onResponseReceivedEndpoints: [{
    reloadContinuationItemsCommand: { targetId: 'comments-section', continuationItems: [{ commentThreadRenderer: rows[1].data }] },
  }] } });
  assert.equal(threadOf('parent'), rows[1]);
  rows.push(row('parent'));
  assert.equal(threadOf('parent'), null);
  rows.pop();
  const key = 'replies:' + video + ':parent';
  const answer = { body: { actions: [{ createCommentReplyAction: { commentRenderer: model('child') } }] } };
  posted(video + '/missing', answer);
  assert.equal(replies('replies:' + video + ':missing'), 0);
  posted(video + '/parent', answer);
  posted(video + '/parent', answer);
  assert.equal(replies(key), 1);
  assert.equal(onScreen(key), true);
  assert.equal(voteTarget(video, 'child'), true);
  location.search = 'v=BBBBBBBBBBB';
  assert.deepEqual(watchControls.commentTools({ id: video }), {});
  assert.equal(onScreen(key), false);
  posted(video + '/parent', { body: { actions: [{ createCommentReplyAction: { commentRenderer: model('late') } }] } });
  assert.equal(replies(key), 1);
});

test('recovery reads only the matching owner, submission, attempt and exact target', t => {
  const owner = page(t, '/');
  const target = 'video.hide';
  const args = { owner, target, id: 'recovery', attempt: 'first' };
  begin({ target, submissionId: args.id, attemptId: args.attempt, kinds: /^feedback$/, mentions: [['feedbackTokens', 'one']] });
  assert.deepEqual(commandControls.previous(args), {});
  settle({ kind: 'feedback', sentAt: Date.now(), status: 200, asked: { feedbackTokens: ['one'] },
    body: { feedbackResponses: [{ isProcessed: true }] } });
  assert.deepEqual(commandControls.previous(args), { status: 'confirmed' });
  for (const different of [{ owner: 'guest' }, { owner: 'wrong' }, { target: 'another.hide' }, { id: 'later' }, { attempt: 'second' }])
    assert.deepEqual(commandControls.previous({ ...args, ...different }), {});
  begin({ target, submissionId: 'later', attemptId: 'second', kinds: /^feedback$/, mentions: [['feedbackTokens', 'two']] });
  settle({ kind: 'feedback', sentAt: Date.now(), status: 200, asked: { feedbackTokens: ['two'] },
    body: { feedbackResponses: [{ isProcessed: false }] } });
  assert.deepEqual(commandControls.previous({ ...args, id: 'later', attempt: 'second' }), { status: 'rejected' });
  assert.deepEqual(commandControls.previous(args), { status: 'confirmed' });
  window.ytcfg.get = () => false;
  assert.deepEqual(commandControls.previous(args), {});
});

test('the inbox keeps supplied groups and a comment only on the exact watch destination', () => {
  const videoId = 'AAAAAAAAAAA', path = '/watch?v=' + videoId;
  const notifications = url => readPage({ contents: { multiPageMenuNotificationSectionRenderer: {
    header: { multiPageMenuNotificationSectionHeaderRenderer: { title: 'Today' } },
    items: [{ notificationRenderer: { shortMessage: 'Demo mentioned you in a comment', read: false,
      navigationEndpoint: { watchEndpoint: { videoId }, commandMetadata: { webCommandMetadata: { url } } } } }],
  } } }, '/feed/notifications');
  const linked = path + '&lc=Comment.Reply';
  const page = notifications(linked);
  assert.equal(validInbox(page), true);
  assert.equal(page.rows[0].data.title, 'Today');
  assert.equal(page.rows[1].data.fresh, true);
  assert.equal(page.rows[1].data.path, linked);
  for (const url of ['https://elsewhere.example' + linked, linked + '&lc=other', linked + '&v=' + videoId,
    linked + '%2Fbad', '/watch?v=BBBBBBBBBBB&lc=Comment', 'https://u@youtube.com' + linked])
    assert.equal(notifications(url).rows[1].data.path, path);
  assert.equal(validInbox({ rows: [{ kind: 'video' }] }), false);
});
