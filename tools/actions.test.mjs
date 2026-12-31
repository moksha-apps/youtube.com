import assert from 'node:assert/strict';
import test from 'node:test';
import { readPage, readWatch } from '../site/normalize.ts';
import { commandControls, commands } from '../site/commands.ts';
import { account } from '../site/identity.ts';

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
