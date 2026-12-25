import { definePageModule, feed, value, type PageRuntime } from '@moksha/page';
import { lists, suggested, took } from './browse.ts';
import { commandControls, commands } from './commands.ts';
import { settle, writeEvidence } from './evidence.ts';
import { account, GUEST, inEnglish, ORIGIN, ownerId, tidyAddress } from './identity.ts';
import { listen } from './network.ts';
import { playerControls, startPlayer } from './player.ts';
import { connect, info } from './store.ts';
import { rowControls } from './rows.ts';
import { saveControls, saves } from './saves.ts';
import { begin, onScreen, watchControls, watched } from './watch.ts';

/** The app watches the plain names in the page that browses and the `player` names in the page that plays. */
const shared = {
  /** A page's own record: its title, tabs and filters, or what a video says about itself. */
  info: feed({ shape: 'value', keyed: true }),
  /** How far a list has come. */
  timeline: feed({ shape: 'value', keyed: true }),
  /** One part of a list. */
  batch: feed({ keyed: true }),
};

/** The ring at the end of a list turns for as long as the page is open, although the app covers it. */
function quiet() {
  const style = new CSSStyleSheet();
  style.replaceSync('ytm-continuation-item-renderer .spinner{animation-play-state:paused!important}');
  document.adoptedStyleSheets.push(style);
}

function start(page: PageRuntime) {
  if (page.location.origin !== ORIGIN) return;
  quiet();
  tidyAddress();
  connect(page, onScreen);
  listen(answer => {
    settle(answer);
    if (answer.kind === 'suggest') return suggested(answer);
    took(answer);
    watched(answer);
    saves(answer);
  });
  startPlayer(page);

  let phase = '';
  const look = () => {
    const owner = ownerId();
    if (owner !== null && !inEnglish()) return false;
    const next = owner === null ? 'pending' : owner === GUEST ? 'guest' : 'ready';
    if (next !== phase) page.feed('session').set({ phase: phase = next });
    if (owner !== null) info('me', { owner: account() });
    return owner !== null && begin();
  };
  // YouTube writes who is signed in while the document is read, a little before it is complete.
  const early = setInterval(() => { if (look()) clearInterval(early); }, 50);
  page.onDocument(look);
}

/** Whether the website's own chat of this video is there to read. */
const drawn = ({ id }: { id: string }) => ({
  ready: location.pathname === '/live_chat' && new URLSearchParams(location.search).get('v') === id
    && !!document.querySelector('yt-live-chat-text-message-renderer, yt-live-chat-message-renderer, yt-live-chat-viewer-engagement-message-renderer'),
});

export default definePageModule({
  start,
  readers: {
    ...shared,
    playerInfo: shared.info,
    playerTimeline: shared.timeline,
    playerBatch: shared.batch,
    /** Whether someone is signed in, without saying who. */
    session: feed({ shape: 'value' }),
    playback: feed({ shape: 'value' }),
    choices: feed({ shape: 'value' }),
    account: value(account),
    writeEvidence: value(writeEvidence),
  },
  commands,
  controls: { drawn, ...lists, ...playerControls, ...watchControls, ...saveControls, ...rowControls, ...commandControls },
  // Every command names the account it was asked for, so none can run for another.
  allowCommand: (_, __, args) => {
    const owner = (args as { owner?: unknown } | null)?.owner;
    return typeof owner === 'string' && owner !== GUEST && account() === owner;
  },
});
