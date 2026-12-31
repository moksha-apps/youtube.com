import assert from 'node:assert/strict';
import test from 'node:test';
import { readPage, readWatch } from '../site/normalize.ts';
import { commandControls, commands } from '../site/commands.ts';
import { account } from '../site/identity.ts';
import { membership } from '../site/fresh.ts';
import { begin, settle, writeEvidence } from '../site/evidence.ts';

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
    sentAt: Date.now(), body: { status: 'STATUS_SUCCEEDED', responseContext: {} } };
  settle({ ...answer, asked: { playlistId: list, actions: [edit, edit] }, body: { status: 'STATUS_FAILED' } });
  assert.equal(writeEvidence(null, attempt).accepted, undefined);
  settle(answer);
  await checking;
  settle({ ...answer, body: { status: 'STATUS_FAILED' } });
  release(true);
  await pending;
  assert.equal(writeEvidence(null, attempt).accepted, false);
});
