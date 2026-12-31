import type { Control, PageRuntime } from '@moksha/page';
import { go } from './browse.ts';
import { playerResponseNow } from './fresh.ts';
import { account, ownerId } from './identity.ts';
import { timestamp } from './publication.ts';
import { info } from './store.ts';
import { inWindow, isVideo, listIn, only, text, type Json } from './values.ts';

const ROLE = 'moksha-role';
const MOVED = 'moksha-moved';
const ORDERS = 'moksha-orders';
const PART = 'moksha-part';
const STYLE = 'moksha-player';
const STATES: Record<number, string> = { [-1]: 'idle', 0: 'ended', 1: 'playing', 2: 'paused', 3: 'buffering', 5: 'ready' };

/**
 * One page browses and the other plays. The manifest opens the player's page at an address that ends in `#player`,
 * and the browser tab remembers it while the website moves around. The app loads it again at an address with
 * `moksha=player`, because it cannot ask for a part after `#`. It is taken off the address at once.
 */
export const isPlayer = () => {
  try {
    const query = new URLSearchParams(location.search);
    const named = query.get('moksha') === 'player';
    if (named || location.hash === '#player') sessionStorage.setItem(ROLE, 'player');
    if (named) {
      query.delete('moksha');
      history.replaceState(history.state, '', location.pathname + (query.size ? `?${query}` : '') + location.hash);
    }
    return sessionStorage.getItem(ROLE) === 'player';
  } catch { return location.hash === '#player'; }
};

const video = (): HTMLVideoElement | null => document.querySelector('#movie_player video');
/** The website's own player. Every call goes through its public functions. */
const site = (): Json | null => {
  const found = document.querySelector('#movie_player') as Json;
  return typeof found?.getPlayerState === 'function' ? found : null;
};
const ask = <T>(read: () => T, otherwise: T): T => { try { return read() ?? otherwise; } catch { return otherwise; } };

/** The video the page address names. */
export const current = () => {
  const id = location.pathname === '/watch' ? new URLSearchParams(location.search).get('v') : /^\/shorts\/([\w-]{11})/.exec(location.pathname)?.[1];
  return isVideo(id) ? id : null;
};

const isShort = () => location.pathname.startsWith('/shorts/');

let dressed = true;
/** The app shows its controls over the bottom of the picture, where the captions are. */
let raised = false;
/** How far the picture grows past its frame, when the person fills the window with it. */
let zoom = 1;
/** How much of the window's height the picture has, from its top. The rest of the window is the app's own page. */
let part = 0;

/**
 * Lets the picture fill the part of the window that the app shows, and hides the rest of the page. During an ad the
 * website's own controls stay, because skipping or opening an ad is between the person and YouTube.
 */
const CAPTION_STYLES = {
  size: new Map([['Small', '14px'], ['Large', '22px'], ['Extra large', '28px']]),
  color: new Map([['Cream', '#f7f1e6'], ['Yellow', '#ffe66b'], ['Cyan', '#8cf0ff']]),
  back: new Map([['Dark', 'rgba(35,26,29,.85)'], ['Black', '#000'], ['None', 'transparent']]),
  font: new Map([['Serif', 'serif'], ['Monospace', 'monospace']]),
  edge: new Map([['Shadow', '2px 2px 3px #000'], ['Outline', '-1px -1px 0 #000,1px -1px 0 #000,-1px 1px 0 #000,1px 1px 0 #000']]),
};

/** Inspect the original controls synchronously. Restore our cover before any input, await or paint.
 * Leave the player's dimensions and the document's scroll position untouched. */
let cover: CSSStyleRule | undefined;
export function underVideo<T>(read: () => T): T {
  const rule = cover;
  if (!rule || !document.documentElement.classList.contains('moksha-fill') || rule.style.visibility !== 'hidden') return read();
  const priority = rule.style.getPropertyPriority('visibility');
  rule.style.removeProperty('visibility');
  try { return read(); }
  finally { rule.style.setProperty('visibility', 'hidden', priority); }
}

/** YouTube can keep a working control above the scrolled picture. Ignore only the applet's cover. */
export function drawnControl(element: Element) {
  const rect = element.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0 && !element.closest('[inert], [hidden], [aria-hidden=true]') &&
    getComputedStyle(element).visibility === 'visible';
}

export function oneControl(elements: HTMLElement[]) {
  const seen = elements.filter(drawnControl);
  const choices = seen.filter(one => !seen.some(other => other !== one && one.contains(other)));
  return choices.length === 1 ? choices[0]! : null;
}

function dress() {
  const root = document.documentElement;
  if (!root) return;
  if (!document.getElementById(STYLE)) {
    const style = document.createElement('style');
    style.id = STYLE;
    style.textContent = `
      html.moksha-fill,html.moksha-fill body{background:#000!important}
      html.moksha-fill body *:not(#movie_player):not(#movie_player *){visibility:hidden!important}
      html.moksha-fill #movie_player{visibility:visible!important;background:#000!important}
      html.moksha-watch #player-container-id{position:fixed!important;inset:var(--moksha-top,0px) 0 auto 0!important;width:100vw!important;height:var(--moksha-part,min(56.25vw,50vh))!important;padding:0!important;margin:0!important;z-index:9999!important;transform:none!important}
      html.moksha-watch #player-container-id #player{width:100%!important;height:100%!important;padding:0!important}
      html.moksha-watch #movie_player{width:100%!important;height:100%!important}
      html.moksha-fill:not(.moksha-ad) #player-control-container,html.moksha-fill #player-cinematics-container{display:none!important}
      html.moksha-fill[data-caption-size] #movie_player .ytp-caption-segment {font-size:var(--caption-size)!important}
      html.moksha-fill[data-caption-color] #movie_player .ytp-caption-segment {color:var(--caption-color)!important}
      html.moksha-fill[data-caption-back] #movie_player .ytp-caption-segment {background:var(--caption-back)!important}
      html.moksha-fill[data-caption-font] #movie_player .ytp-caption-segment {font-family:var(--caption-font)!important}
      html.moksha-fill[data-caption-edge] #movie_player .ytp-caption-segment {text-shadow:var(--caption-edge)!important}
      html.moksha-raised #movie_player .ytp-caption-window-bottom{transform:translateY(-40px)!important}
      @media (orientation:landscape){html.moksha-raised #movie_player .ytp-caption-window-bottom{transform:translateY(-68px)!important}}
      html.moksha-fill:not(.moksha-watch) #movie_player .ytp-caption-window-top{transform:translateY(60px)!important}
      html.moksha-watch:not(.moksha-ad) #movie_player video{transform:scale(var(--moksha-zoom,1))}
      html.moksha-ad #player-container-id *{visibility:visible!important}`;
    root.append(style);
    cover = [...style.sheet?.cssRules ?? []].find((rule): rule is CSSStyleRule =>
      rule instanceof CSSStyleRule && rule.style.visibility === 'hidden');
  }
  const fill = dressed && current() !== null;
  const watch = fill && location.pathname === '/watch';
  const before = root.className + root.style.getPropertyValue('--moksha-part');
  if (part) root.style.setProperty('--moksha-part', `${part * 100}vh`);
  root.style.setProperty('--moksha-zoom', String(zoom));
  root.classList.toggle('moksha-fill', fill);
  root.classList.toggle('moksha-watch', watch);
  root.classList.toggle('moksha-raised', fill && raised);
  root.classList.toggle('moksha-ad', fill && !!document.querySelector('#movie_player.ad-showing'));
  if (root.className + root.style.getPropertyValue('--moksha-part') !== before) dispatchEvent(new Event('resize'));
}

/**
 * The browser keeps the system's bar at the bottom out of what it calls visible, and moves that part down when the page
 * scrolls. The picture goes with it, since the app shows the top of the page.
 */
function pin() {
  const top = visualViewport?.offsetTop ?? 0;
  document.documentElement?.style.setProperty('--moksha-top', `${top}px`);
}

/** YouTube sees a picture-in-picture window, where it may hold a video back. That is its own decision. */
const small = () => ask(() => site()?.getVisibilityState(), 0) === 7;

let runtime: PageRuntime | null = null;
let last = '';
let lastAt = 0;
let choices = '';
/**
 * The video a person asked for. The website may need a moment to start it. Without an `id` any Short will do, and the
 * website picks it. It belongs to this document alone: a new one starts nothing until the app has asked again.
 */
let wanted: { id: string; path: string; from: number; movedAt: number; moves: number; owner: string; request: string } | null = null;
/** The last press that this document agreed to, by the app's own name for it. The app compares it with what it asked for. */
let granted = '';
/** The video that press was for, once it has a name. */
let meant = '';
/** The last move that was made for a request. The tab keeps it, so the same request does not load its page over and over. */
let moved: { request: string; at: number; moves: number } | null = null;

/** What the app names must be who this page belongs to now. A page that belongs to nobody yet matches nobody. */
const mine = (owner: unknown): owner is string => typeof owner === 'string' && owner !== '' && account() === owner;
const named = (request: unknown) => typeof request === 'string' ? request : '';

/** The clock of this document. Nobody can set it, so a deadline on it holds. */
const clock = () => performance.now();
/** The longest that a press may wait for its video, whatever the app says. */
const PATIENCE = 30_000;

/**
 * A press of Play that nobody has taken back. Without one this page is silent and pauses whatever starts in it. It
 * belongs to one person, one video and one document. It has to lead to a moving picture before `until`, and it ends with
 * the first pause that is neither this page's own nor the end of the video.
 */
type Press = {
  owner: string; request: string; until: number;
  /** Empty for a Short that the website still has to pick, which is any but `not`. */
  id: string; not: string;
  /** The browser has begun to play the video since the press. */
  went: boolean;
  /** The picture of the video itself, not of an advertisement, has moved on once. From then on the press has no time limit. */
  ran: boolean;
  /** The piece whose picture has been seen to move on, see {@link advances}. Only that piece has sound, and none has it during an ad. */
  sounds: string;
  /** Asked for without sound. It never gets any, and its end is not the end of what the person watches. */
  silent?: boolean;
};
let held: Press | null = null;

/** The player that has been given its sound back since this page last took it away. */
let loud: Json | null = null;
/** The person has muted YouTube's own player. It stays so until they turn the sound on, there or in the app. */
let theirs = false;
/** What this page has muted itself. */
const quieted = new WeakSet<HTMLMediaElement>();
/** Which document speaks, and how often it has. Something it said can arrive after a later one has begun. */
let documentName = `${performance.timeOrigin}-${Math.random()}`;
let words = 0;

/**
 * Every command has a number of its own, and every press has a name. A command that was overtaken on its way does nothing,
 * and neither does one for a press that has ended. The browser tab keeps both, so a new document knows them too.
 */
let latest = '', over = '';
/** The parts of a name: which player of the app gave it, and the number it gave. */
const parts = (name: string) => {
  const found = /^(\d{1,20})-(\d{1,9})$/.exec(name);
  return found ? [found[1]!.padStart(20, '0'), found[2]!.padStart(9, '0')].join('-') : '';
};
function remember() { try { sessionStorage.setItem(ORDERS, JSON.stringify([latest, over, theirs])); } catch { /* This document still knows. */ } }
/** Whether the command [order] is the newest one so far. From here on it is. */
function due(order: unknown): order is string {
  const next = parts(named(order));
  if (!next || next <= parts(latest)) return false;
  latest = order as string;
  remember();
  return true;
}
/** Nothing can start under [request] or an earlier name any more. */
function finish(request: string) { if (parts(request) > parts(over)) { over = request; remember(); } }
/** What is left of a press, or 0 when it has ended or was never a real one. The app says when it runs out, by the clock both sides share. */
function patience(request: unknown, until: unknown) {
  const name = parts(named(request));
  if (!name || name <= parts(over) || typeof until !== 'number' || !Number.isFinite(until)) return 0;
  return Math.max(0, Math.min(until - Date.now(), PATIENCE));
}

/** An offline player or a missed start alone cannot establish the end of a broadcast. */
export function broadcast(id: string, response: Json, now = Date.now()) {
  const details = response?.videoDetails;
  if (!isVideo(id) || details?.videoId !== id) return;
  const event = response.microformat?.playerMicroformatRenderer?.liveBroadcastDetails;
  const status = response.playabilityStatus;
  if (event?.isLiveNow === true || details.isLive === true) return { status: 'live' };
  if (!event && !details.isUpcoming && status?.status !== 'LIVE_STREAM_OFFLINE') return;
  const start = timestamp(event?.startTimestamp);
  const end = timestamp(event?.endTimestamp);
  if (end !== undefined && end <= now && !details.isUpcoming && (start === undefined || start <= end))
    return { status: 'ended' };
  const offline = status?.liveStreamability?.liveStreamabilityRenderer?.offlineSlate?.liveStreamOfflineSlateRenderer;
  const scheduled = timestamp(offline?.scheduledStartTime) ?? start;
  if (details.isUpcoming === true || status?.status === 'LIVE_STREAM_OFFLINE' || scheduled && scheduled > now)
    return { status: 'waiting', startsAt: scheduled ? Math.floor(scheduled / 1000) : undefined };
}

// A refresh only reads metadata. It never navigates, seeks or starts the player.
async function refreshBroadcast({ id }: { id: string }) {
  const player = site();
  const matches = () => {
    if (!isVideo(id) || !isPlayer() || isShort() || current() !== id || player !== site()) return false;
    // The waiting page may not have mounted a media element yet.
    const active = ask(() => player?.getVideoData()?.video_id, '');
    return !player?.classList.contains('ad-showing') && (!active || active === id);
  };
  if (!matches()) return {};
  try {
    const response = await playerResponseNow(id);
    const result = broadcast(id, response);
    if (result && matches()) return { id, ...result };
  } catch { /* Keep the previous schedule available for retry. */ }
  return {};
}

function snapshot(): Json {
  const player = site(), media = video();
  const id = current();
  const short = isShort();
  // Until YouTube has picked a Short, nothing here is the one that was asked for.
  if (wanted && !wanted.id) return { id: null, short: false, state: 'opening' };
  if (wanted && leaving) return { id, short, state: 'opening' };
  if (!player || !id) return { id, short, state: id ? 'opening' : 'idle' };
  const data: Json = ask(() => player.getVideoData(), {});
  // While the website moves on, its player is empty or still holds the video before.
  if (data.video_id !== id) return { id, short, state: 'opening' };
  // Between two Shorts the website puts its player out of sight. It stays there when the next one does not load.
  if (short && player.closest('.ytShortsCarouselHidePlayer')) return { id, short, state: 'opening' };
  const at: Json = ask(() => player.getProgressState(), {});
  const ad = player.classList.contains('ad-showing');
  const response = ask(() => player.getPlayerResponse(), null) as Json;
  const refused = response?.playabilityStatus;
  const error = refused && refused.status !== 'OK' ? String(refused.reason || refused.messages?.[0] || refused.status) : data.errorCode ? String(data.errorCode) : '';
  const live = data.isLive === true;
  const state = ask(() => player.getPlayerState(), -1);
  // A video that is paused while it loads stays in the loading state.
  const held = state === 3 && !wanted && !!media && media.paused && media.readyState > 1;
  // YouTube calls the video paused while an ad plays before or in it.
  return {
    id, short, state: error && !(media && media.readyState > 1) ? 'failed' : ad && media ? media.paused ? 'paused' : 'playing' : held ? 'paused' : STATES[state] ?? 'idle',
    time: at.current ?? 0, duration: at.duration ?? 0, buffered: at.loaded ?? 0,
    broadcast: !ad && !short ? broadcast(id, response) : undefined,
    live, start: live ? at.seekableStart ?? 0 : 0, end: live ? at.seekableEnd ?? 0 : 0, head: live && at.isAtLiveHead === true,
    ad, rate: ask(() => player.getPlaybackRate(), 1), quality: ask(() => player.getPlaybackQuality(), ''),
    muted: ask(() => player.isMuted(), false), width: media?.videoWidth ?? 0, height: media?.videoHeight ?? 0,
    floats: data.backgroundable === true, title: String(data.title ?? ''), by: String(data.author ?? ''), error,
  };
}

/** YouTube's player has played in this document, so it can move to another video without loading again. */
let warm = false;

/** The request this document was opened for. The one before it still shows its own video for a moment. */
let arrived = '';

/** A video that failed is loaded again. What this document still says about it is old. */
let leaving = false;

/** The last press ended with a pause in this page. That can be the person's own choice, so only their next Play starts anything. */
let rested = false;
/** The website went from the open video to this one by itself. The app starts nothing because of that. */
let strayed = '';
/** The press whose video was seen to run until its own end. Only that lets the app go on with another video. */
let finished = '';
/** The video of the last press has played here, so another one in its place is a move and not a page that still loads. */
let came = false;
/** The stops this page has made itself and the browser has not told about yet, for each player of the browser. Any other pause is somebody's. */
const issued = new WeakMap<HTMLMediaElement, number>();
/** Names what a player of the browser holds. It gets another name when something else is loaded into it. */
const serials = new WeakMap<HTMLMediaElement, number>();
let serial = 0, seeks = 0;
const piece = (media: HTMLMediaElement) => serials.get(media) ?? (serials.set(media, ++serial), serial);
/** What plays at this moment. A jump, another file, another size that was asked for or an advertisement makes it another piece. */
const running = (media: HTMLMediaElement, ad: boolean) => `${piece(media)}/${seeks}${ad ? '/ad' : ''}`;
/** Where the picture was when it was looked at first. */
let step: { press: Press; piece: string; at: number; time: number } | null = null;

/** The move to another Short that waits until the comments are closed. */
let closing: ReturnType<typeof setTimeout> | undefined;

/** Until when the person visits this page itself, as the app said last, and whose visit it is. */
let visit = 0, visitor = '';
/** The website's own Play, as a finger pressed it during a visit, and the video that was open then. It counts for one start. */
let clicked: { at: number; id: string } | null = null;
/** Where the website draws that Play. A press on anything else, such as its settings or the time line, starts nothing. */
const PLAYS = '.player-control-play-pause-icon,.ytp-large-play-button,.ytp-cued-thumbnail-overlay,.ytp-play-button';

function want(next: typeof wanted) { wanted = next; }

/** The page has this video open, and the player holds that one too. */
const holds = (id: unknown): id is string => typeof id === 'string' && isVideo(id) && current() === id && ask(() => site()?.getVideoData()?.video_id, '') === id;
const ours = () => !!held?.id && !leaving && holds(held.id);

function allow(press: Pick<Press, 'owner' | 'id' | 'request' | 'until' | 'silent'> & { not?: string }) {
  clearTimeout(closing);
  closing = undefined;
  want(null);
  held = { not: '', ...press, went: false, ran: false, sounds: '' };
  held.went = ours() && video()?.paused === false;
  granted = press.request;
  meant = press.id;
  rested = came = false;
  step = null;
  strayed = finished = '';
}

/** Notes that the open video itself came to its end while it moved. A jump to the end, an advertisement and a change of the address are none. */
function finishes() {
  const media = video();
  if (media?.ended && held?.request && !held.silent && held.ran && held.sounds === running(media, false) && ours() && !isShort() &&
    !site()?.classList.contains('ad-showing')) finished = held.request;
}

/** Ends the press. Nothing brings it back, unless the app only [waits] for a proof and asks again under the same name. */
function revoke(waits = false) {
  if (held && !waits) finish(held.request);
  held = null;
  want(null);
  clearTimeout(closing);
  closing = undefined;
  cancelPreview?.();
}

/** A player that has its sound is muted by nobody but the person. */
function noticed() {
  if (!loud || loud !== site()) return;
  const off = ask(() => loud!.isMuted(), theirs);
  if (off !== theirs) { theirs = off; remember(); }
}

/** Takes the sound away from everything in the page, and with [stop] pauses it too. True when nothing plays any more. */
function silence(stop: boolean) {
  noticed();
  loud = null;
  const player = site();
  if (player && !ask(() => player.isMuted(), false)) ask(() => player.mute(), null);
  const all = [...document.querySelectorAll<HTMLMediaElement>('video,audio')];
  for (const media of all) if (!media.muted) { media.muted = true; quieted.add(media); }
  if (!stop) return true;
  if (all.some(media => !media.paused) || ask(() => player?.getPlayerState(), -1) === 1) {
    const ran = all.filter(media => !media.paused);
    ask(() => player?.pauseVideo(), null);
    for (const media of all) if (!media.paused) media.pause();
    for (const media of ran) if (media.paused) issued.set(media, (issued.get(media) ?? 0) + 1);
  }
  return all.every(media => media.paused);
}

/** How many pieces the website's player held at the last look. */
let loaded = 0;
const known = (long: number) => Number.isFinite(long) && long > 0;

/**
 * Keeps everything but the open video silent. What plays elsewhere in the page is paused too. What plays inside the
 * website's player is left running, because it can be an advertisement. Empty when it is certain that the open video is
 * the only thing to hear: nothing else had sound, and no sign of an advertisement is there, whichever way it is shown.
 * Otherwise it says in a word why not, and `loaded` is how many pieces the player holds. Neither says anything of the video.
 */
function alone(media: HTMLVideoElement) {
  const player = site();
  let why = player?.classList.contains('ad-interrupting') === true || ask(() => player?.getAdState(), -1) === 1 ? 'ad' : '';
  loaded = media.readyState > 0 ? 1 : 0;
  const long = ask(() => player?.getDuration(), 0);
  for (const other of document.querySelectorAll<HTMLMediaElement>('video,audio')) {
    if (other === media) continue;
    const inside = ask(() => player?.contains(other), false) === true;
    if (!other.muted) {
      if (!other.paused) why ||= 'other';
      other.muted = true;
      quieted.add(other);
    }
    if (inside) {
      // Two loaded pieces in one player, and the website does not name the one it shows. Only its length can tell them apart: this
      // one has to be as long as the player says, and the other one must not be. A length that is not known tells nothing, and
      // one without an end is such a length too.
      if (other.readyState > 0) loaded++;
      if (!other.paused) why ||= 'other';
      else if (other.readyState > 0 && ![media.duration, other.duration, long].every(known)) why ||= 'unknown';
      else if (other.readyState > 0 && !(Math.abs(media.duration - long) <= 2 && Math.abs(other.duration - long) > 2)) why ||= 'alike';
    } else if (!other.paused) {
      other.pause();
      if (other.paused) issued.set(other, (issued.get(other) ?? 0) + 1); else why ||= 'other';
    }
  }
  return why;
}

/**
 * Whether the picture really moves on. The player also says that it plays while its first picture stands still. So two
 * looks at the same press, piece and advertisement have to show progress that no jump explains.
 */
function advances(press: Press, media: HTMLVideoElement, ad: boolean) {
  if (media.paused || media.ended || media.seeking) { step = null; return false; }
  const next = { press, piece: running(media, ad), at: media.currentTime, time: clock() };
  const before = step;
  if (!before || before.press !== press || before.piece !== next.piece) { step = next; return false; }
  const went = next.at - before.at, took = (next.time - before.time) / 1000;
  if (went < 0 || went > took * Math.max(media.playbackRate || 1, 1) + .5) { step = next; return false; }
  return took >= .2 && went >= .04;
}

/** Gives the open video the sound that this page took away. What the person muted stays muted. When the browser answers with a pause, that pause is final too. */
function sound() {
  const player = site(), media = video();
  if (!player || !media) return;
  if (theirs) { loud = player; return; }
  if (loud === player && !quieted.has(media)) return;
  if (loud !== player) ask(() => player.unMute(), null);
  media.muted = false;
  quieted.delete(media);
  if (!ask(() => player.isMuted(), false)) loud = player;
}

/** Ends a press because of a pause that nobody can account for. Only the person's next Play starts the video. */
function interrupted() { revoke(); rested = true; }

/** The video of the press [request] stands still although it had begun, and this page did not stop it. The browser has only not said so yet. */
function broken(request: unknown) {
  const media = video();
  if (!held || held.request !== request || !held.went || !ours() || !media?.paused || media.ended || issued.get(media)) return false;
  interrupted();
  return true;
}

/** Ends a press that has lost its person, its time, or the visit it was made in. */
function check() {
  if (visit && clock() > visit) visit = 0;
  if (held && (!mine(held.owner) || !held.ran && clock() > held.until || !held.request && !visit)) { revoke(); rested = true; }
}

/** What the browser itself says about the picture. It comes earlier than the player's own word. */
function told(event: Event) {
  const media = event.target as HTMLVideoElement;
  if (media === video()) {
    if (event.type === 'play') {
      const press = clicked;
      clicked = null;
      if (press && !held && clock() - press.at < 1_000 && visit > clock() && mine(visitor) && holds(press.id))
        allow({ owner: visitor, id: press.id, request: '', until: clock() + PATIENCE });
    }
    if (event.type === 'seeking') seeks++;
    if (event.type === 'emptied') {
      serials.delete(media);
      // Something else is loaded into it, without a word about a pause. What had not moved yet may begin once more.
      if (held && !held.ran) held.went = false;
    }
    if ((event.type === 'play' || event.type === 'playing') && held && ours()) held.went = true;
    // It counts even when the video plays again by now. The end of a video is the only pause that explains itself.
    if (event.type === 'pause' && !issued.get(media) && !media.ended && held && ours()) interrupted();
  }
  if (event.type === 'emptied' || event.type === 'playing') issued.delete(media);
  else if (event.type === 'pause') {
    const left = (issued.get(media) ?? 0) - 1;
    if (left > 0) issued.set(media, left); else issued.delete(media);
  }
  report();
}

/**
 * Moves to the video that is wanted. While YouTube is still starting it does not hear about a move inside its
 * document, or puts its first address back. The first video therefore loads as a page of its own.
 */
function move() {
  if (!wanted) return;
  const { path } = wanted;
  want({ ...wanted, movedAt: Date.now(), moves: wanted.moves + 1 });
  moved = { request: wanted.request, at: wanted.movedAt, moves: wanted.moves };
  try { sessionStorage.setItem(MOVED, JSON.stringify(moved)); } catch { /* The app gives up after a few tries. */ }
  // The website finds the Shorts that follow only when a page starts with a Short.
  if (warm && wanted.moves === 1 && !leaving && !path.startsWith('/shorts/')) go(path); else if (leaving || !opened(path, wanted.id) || wanted.moves > 1) location.assign(path);
}

/** Whether the page has this video open in the way the address asks for. The same video can be a Short and a common one. */
export const opened = (path: string, id: string) => current() === id && isShort() === path.startsWith('/shorts/')
  && listIn(location.href) === listIn(path);

/** A move that led nowhere is made again as a page of its own, twice at most. */
function persist() {
  if (wanted && wanted.moves < 3 && Date.now() - wanted.movedAt > 10_000 && (!opened(wanted.path, wanted.id) || snapshot().state === 'opening')) move();
}

/**
 * With Autoplay on, the website counts down to its own next video. The app asks that itself, so only this one countdown
 * is cancelled. In another language the button is not found, and the app decides about the video once the website has moved.
 */
function hold() {
  if (dressed) only([...document.querySelectorAll<HTMLElement>('player-endscreen button')].filter(one => /^cancel$/i.test((one.textContent ?? '').trim())))?.click();
}

/** Tells of an advertisement at the moment YouTube marks one, and not only at the next look. */
const marks = typeof MutationObserver === 'undefined' ? null : new MutationObserver(() => {
  if (watched?.classList.contains('ad-showing') !== marked) report();
});
let watched: Element | null = null, marked = false;

function report(soon = true) {
  if (!isPlayer()) return;
  const player = site();
  if (marks && player !== watched) {
    marks.disconnect();
    if (player) marks.observe(player, { attributes: true, attributeFilter: ['class'] });
    watched = player;
  }
  marked = player?.classList.contains('ad-showing') === true;
  noticed();
  dress();
  hold();
  check();
  finishes();
  const open = current();
  if (held && !held.id && isShort() && open && (held.not ? open !== held.not : arrived === held.request)) {
    held.id = meant = open;
    if (wanted) want({ ...wanted, id: open, path: `/shorts/${open}` });
  }
  persist();
  const now = snapshot();
  if (previewMedia && (previewMedia.media !== video() || previewMedia.id !== now.id || now.ad || now.live))
    cancelPreview?.();
  if (now.state === 'playing') warm = true;
  if (came && meant && open && open !== meant && strayed !== open) {
    revoke();
    strayed = open;
  }
  if (held && ours()) {
    const media = video();
    // What cannot be told apart has no sound, and it has to be seen moving again afterwards.
    const why = media ? alone(media) : 'none';
    const clear = !why;
    now.loaded = media ? loaded : 0;
    now.unsure = why;
    if (!clear) { held.sounds = ''; step = null; }
    if (now.state === 'playing') {
      came = true;
      if (media && clear && held.sounds !== running(media, now.ad)) {
        held.sounds = '';
        if (advances(held, media, now.ad)) held.sounds = running(media, now.ad);
      }
      if (held.sounds && !now.ad) held.ran = true;
    }
    else if (held.went && media?.paused && !media.ended && media.readyState > 0 && !issued.get(media)) interrupted();
    // Until it plays, the player still speaks about the end it had reached before.
    else if (now.state === 'ended' && !held.ran) now.state = 'buffering';
    else if (now.state === 'ended' && !isShort()) revoke();
  }
  // What was wanted has come with its ad. The video itself counts once it has moved on.
  if (wanted && now.id === wanted.id && now.state === 'playing' && (now.ad || (video()?.currentTime ?? 0) > wanted.from + 1)) want(null);
  if (!held) silence(true);
  else if (!ours()) silence(false);
  else {
    // Only what has never begun is asked for again.
    if (wanted && !held.went && !now.ad && (now.state === 'idle' || now.state === 'ready' || now.state === 'paused') && !small()) ask(() => site()?.playVideo(), null);
    const media = video();
    // An advertisement is silent, and after it the video has to be seen moving again. So it is after every jump.
    if (!media || now.ad || held.silent || held.sounds !== running(media, now.ad)) silence(false);
    else if (now.state === 'playing') sound();
    // The browser can answer sound with a pause, at that very moment.
    broken(held.request);
  }
  now.request = granted;
  if (rested) now.rested = true;
  if (strayed) now.strayed = strayed;
  if (finished) now.finished = finished;
  if (theirs) now.quiet = true;
  const media = video();
  if (media && held?.sounds && held.sounds === running(media, now.ad) && now.state === 'playing' && ours() && !media.paused) now[held.silent ? 'silent' : 'heard'] = true;
  if (media) { now.media = running(media, now.ad === true); now.clock = media.currentTime; }
  const { time, buffered, start, end, clock: _, ...state } = now;
  const steady = JSON.stringify(state);
  const since = Date.now() - lastAt;
  if (steady === last && (!soon || since < 250) && since < 1000) return;
  if (steady !== last || now.state === 'playing' || soon || since > 5000) {
    last = steady;
    lastAt = Date.now();
    runtime?.feed('playback').set({ ...now, sentAt: lastAt, document: documentName, word: ++words });
    if (now.state === 'playing' || now.state === 'paused') offer(now.id);
  }
}

/** The captions of this video, as YouTube describes them. The website loads its caption part only when one is shown. */
const captions = (): Json[] => ask(() => site()?.getPlayerResponse()?.captions?.playerCaptionsTracklistRenderer?.captionTracks, []);

export function audioTracks(player: Json): Json[] {
  if (typeof player?.setAudioTrack !== 'function' || typeof player?.getAudioTrack !== 'function') return [];
  const tracks = ask(() => player.getAvailableAudioTracks(), []);
  return Array.isArray(tracks) ? tracks.filter(one => typeof one?.languageInfo?.id === 'string' && one.languageInfo.id &&
    typeof one.languageInfo.displayName === 'string' && one.languageInfo.displayName).slice(0, 60) : [];
}

/** What YouTube can translate captions into. */
const languages = (): Json[] => {
  const all = ask(() => site()?.getPlayerResponse()?.captions?.playerCaptionsTracklistRenderer?.translationLanguages, []);
  return Array.isArray(all) ? all.filter(one => typeof one?.languageCode === 'string' && /^[\w-]{2,20}$/.test(one.languageCode)).slice(0, 300) : [];
};

/** What can be chosen for this video. */
function offer(id: string) {
  const player = site();
  if (!player) return;
  const tracks = captions();
  if (isShort() && id && current() === id) {
    const details = ask(() => player.getPlayerResponse()?.videoDetails, null);
    if (details?.videoId === id && typeof details.shortDescription === 'string') {
      info(`description:${id}`, { text: details.shortDescription.slice(0, 5000) });
    }
  }
  const track: Json = ask(() => player.getOption('captions', 'track'), {});
  const data: Json[] = ask(() => player.getAvailableQualityData(), []);
  const audio = audioTracks(player);
  const active = ask(() => player.getAudioTrack()?.languageInfo?.id, '');
  const value = {
    id, audio: audio.map(track => ({ id: track.languageInfo.id, label: track.languageInfo.displayName })), active,
    quality: ask(() => player.getPlaybackQuality(), ''), rate: ask(() => player.getPlaybackRate(), 1),
    qualities: (data.length ? data : ask(() => player.getAvailableQualityLevels(), [] as Json[]).map((quality: string) => ({ quality })))
      .map((one: Json) => ({ id: one.quality, label: one.qualityLabel ?? one.quality, playable: one.isPlayable !== false }))
      .filter((one: Json, at: number, all: Json[]) => one.id && one.id !== 'auto' && all.findIndex(other => other.id === one.id) === at),
    rates: ask(() => player.getAvailablePlaybackRates(), [1]),
    tracks: tracks.map(one => ({ code: one.languageCode, name: text(one.name) || one.languageCode, auto: one.kind === 'asr', id: one.vssId ?? '' })),
    track: track?.vss_id ?? '', into: track?.translationLanguage?.languageCode ?? '',
    languages: tracks.some(one => one.vssId === track?.vss_id && one.isTranslatable === true) ? languages().map(one => one.languageCode) : [],
    background: ask(() => player.getVideoData().backgroundable, false) === true,
  };
  const encoded = JSON.stringify(value);
  if (encoded === choices) return;
  choices = encoded;
  runtime?.feed('choices').set(value);
}

/** What the person has started with the website's own Play, in a page that only browses. */
let begun: HTMLMediaElement | null = null;
/**
 * A page that browses never has sound, also while the person looks at it. A video there runs only after a finger on the
 * website's own Play during a visit, and without sound. True when nothing else plays.
 */
function still() {
  const all = [...document.querySelectorAll<HTMLMediaElement>('video,audio')];
  if (visit <= clock()) begun = null;
  for (const media of all) {
    if (!media.muted) media.muted = true;
    if (!media.paused && media !== begun) media.pause();
  }
  return all.every(media => media.paused || media === begun);
}
function browsed(event: Event) {
  const press = clicked;
  if (event.type === 'play' && press && clock() - press.at < 1_000 && visit > clock()) { clicked = null; begun = event.target as HTMLMediaElement; }
  still();
}
let looking: ReturnType<typeof setTimeout> | undefined;

export function startPlayer(page: PageRuntime) {
  runtime = page;
  if (!isPlayer()) {
    for (const event of ['play', 'playing', 'volumechange']) document.addEventListener(event, browsed, true);
    document.addEventListener('click', event => {
      clicked = event.isTrusted && visit > clock() && (event.target as Element | null)?.closest?.(PLAYS) ? { at: clock(), id: '' } : null;
    }, true);
    still();
    return;
  }
  try {
    part = Number(sessionStorage.getItem(PART)) || 0;
    const kept = JSON.parse(sessionStorage.getItem(ORDERS) ?? '[]');
    [latest, over, theirs] = [named(kept[0]), named(kept[1]), kept[2] === true];
    moved = JSON.parse(sessionStorage.getItem(MOVED) ?? 'null');
    arrived = named(moved?.request);
  } catch { /* A new page of the player starts without a video. */ }
  for (const event of ['loadstart', 'emptied', 'play', 'playing', 'pause', 'waiting', 'seeking', 'seeked', 'ended', 'ratechange', 'volumechange', 'loadedmetadata', 'resize', 'error'])
    document.addEventListener(event, target => { if (/^(VIDEO|AUDIO)$/.test((target.target as Element | null)?.nodeName ?? '')) told(target); }, true);
  // While the person visits this page, a finger on the website's own Play is theirs once the browser really starts this video.
  document.addEventListener('click', event => {
    const on = event.target as Element | null, id = current();
    clicked = event.isTrusted && visit > clock() && video()?.paused && on?.closest?.('#movie_player,#player-container-id') && on.closest(PLAYS) && holds(id)
      ? { at: clock(), id } : null;
  }, true);
  // A document that the browser had put aside and brings back speaks anew.
  globalThis.addEventListener('pageshow', event => { if ((event as PageTransitionEvent).persisted) documentName = `${Date.now()}-${Math.random()}`; });
  visualViewport?.addEventListener('scroll', pin);
  visualViewport?.addEventListener('resize', pin);
  setInterval(() => report(false), 250);
  page.onDocument(() => report());
  report();
}

const done = { done: true };
/** Changes the open video, and only when it is the one that was meant and the page is still that person's. */
const withItem = (work: (player: Json, args: any) => void): Control => args => {
  const player = site();
  if (!player || !holds(args?.id) || !mine(args.owner)) return { done: false };
  work(player, args);
  setTimeout(report, 0);
  return done;
};

/** Counts the choices of captions, so that a later one ends the wait of the one before. */
let captioned = 0;

/** Whose page, which video, which press, the number of the command and when the press runs out. */
type Asked = { id?: string; owner?: string; request?: string; order?: string; until?: number };

/** When nothing comes of a start, what plays goes on, now under the name of that start. */
function stays(id: string, request: unknown) {
  if (held?.id !== id || !named(request)) return;
  finish(held.request);
  held.request = granted = named(request);
}

/** Moves on from the Short [id], and only from that one. */
const press = (label: string, { id, owner: asker, request, order, until }: Asked) => {
  const left = patience(request, until);
  if (!mine(asker) || !isShort() || !id || current() !== id || !left || !due(order)) return { done: false };
  const none = (why: object = {}) => { stays(id, request); return { done: false, ...why }; };
  const button = () => only([...document.querySelectorAll<HTMLElement>(`button.ytShortsCarouselShortsA11yNavButton[aria-label="${label}"]`)].filter(inWindow)) as HTMLButtonElement | null;
  // The website names these buttons in its own language. Which is which is not guessed.
  if (!button()) return none({ missing: true });
  // At the first and the last Short the button is there but does nothing.
  if (button()!.disabled) return none();
  const owner = ownerId(), player = site();
  // While the comments are open, the website closes them instead of moving on.
  const open = [...document.querySelectorAll<HTMLElement>('ytm-engagement-panel button[aria-label="Close"]')].filter(inWindow);
  const shut = only(open);
  if (!owner) return none();
  if (open.length && !shut) return none({ missing: true });
  cancelPreview?.();
  allow({ owner: asker, id: '', not: id, request: named(request), until: clock() + left });
  shut?.click();
  // Only from the same Short and for the same person. Anything else has moved on by itself.
  if (shut) closing = setTimeout(() => { if (isShort() && current() === id && ownerId() === owner && site() === player) button()?.click(); }, 400);
  else button()?.click();
  return { done: true };
};

// A preview belongs to the current media element. Use its playback position, not
// elapsed wall time, so a stall or a different playback speed cannot shorten it.
let previewMedia: { media: HTMLVideoElement; id: string } | undefined;
let cancelPreview: (() => void) | undefined;

type Part = { id: string; start: number; end: number };
/** The part of the open video between two times. It plays without sound. {@link ownPreview} starts it for a press, through [begins]. */
function preview({ id, start, end }: Part, begins?: () => void) {
  const player = site(), media = video();
  if (!isPlayer() || !player || !media || !isVideo(id) || current() !== id || isShort() ||
      !Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || end <= start ||
      end - start > 60 || !Number.isFinite(media.duration) || end > media.duration) return { done: false };
  function matches() {
    const data = ask(() => player!.getVideoData(), null);
    return site() === player && video() === media && current() === id && data?.video_id === id &&
      data.isLive !== true && !player!.classList.contains('ad-showing');
  }
  if (!matches() || ![1, 2, 0].includes(player.getPlayerState())) return { done: false };
  cancelPreview?.();
  begins?.();
  function stop() {
    if (cancelPreview !== stop) return;
    cancelPreview = undefined;
    previewMedia = undefined;
    media!.removeEventListener('timeupdate', watch);
    media!.removeEventListener('ended', stop);
    media!.removeEventListener('emptied', stop);
  }
  function watch() {
    if (cancelPreview !== stop) return;
    if (!matches()) return stop();
    if (!media!.seeking && media!.currentTime >= end && !media!.ended) {
      stop();
      player!.pauseVideo();
    }
  }
  try {
    player.seekTo(start, true);
    cancelPreview = stop;
    previewMedia = { media, id };
    media.addEventListener('timeupdate', watch);
    media.addEventListener('ended', stop);
    media.addEventListener('emptied', stop);
    player.playVideo();
    return done;
  } catch {
    stop();
    return { done: false };
  }
}

/** The app's way to a preview. It needs the person, the press and the number, as every other start does. */
export const ownPreview: Control = (asked: (Part & Asked) | undefined) => {
  if (!asked) return { done: false };
  const { id, start, end, owner, request, order, until } = asked;
  const left = patience(request, until);
  if (!mine(owner) || !left || !due(order)) return { done: false };
  const said = preview({ id, start, end }, () => allow({ owner, id, request: named(request), until: clock() + left, silent: true }));
  if (!said.done) stays(id, request);
  setTimeout(report, 0);
  return said;
};

export const playerControls = {
  // The module offers `ownPreview` under this name, so nothing outside this file starts one without a press.
  preview: (asked: Part) => preview(asked), refreshBroadcast,
  /** Opens a video in the page that plays. `path` is an address of YouTube, so a playlist or a time stays with it. `/shorts/` alone opens a Short of YouTube's choice.
   *  With `again` the page is loaded anew, for a video that did not come. The app asks once more under the same `request` when
   *  a new document, or a page that was nobody's for a moment, has proven whose it is. That goes on where the first one led. */
  open: ({ path, again, id: asked, owner, request, order, until }: Asked & { path: string; again?: boolean }) => {
    if (!isPlayer() || !mine(owner) || !/^\/(watch\?|shorts\/)/.test(String(path))) return { done: false };
    const before = moved?.request === request ? moved : null;
    let to = new URL(path, location.origin);
    if (to.pathname === '/shorts/' && before && arrived === request && isShort() && current()) to = new URL(`/shorts/${current()}`, location.origin);
    const id = to.pathname === '/watch' ? to.searchParams.get('v') : to.pathname.split('/')[2];
    if (!isVideo(id) && to.pathname !== '/shorts/') return { done: false };
    const left = patience(request, until);
    // The app names the video and its address. A Short of YouTube's choice has no name yet, or by now the one it led to.
    if (asked !== (id ?? '') && !(asked === '' && /^\/shorts\/$/.test(path)) || !due(order)) return { done: false };
    // It ran under this very name and somebody paused it, or its time is up.
    if (!left || broken(request)) return { done: false, rested: true };
    const target = to.pathname + to.search;
    cancelPreview?.();
    leaving = false;
    allow({ owner, id: id ?? '', request: named(request), until: clock() + left });
    const there = opened(target, id ?? '');
    const failed = !before && (current() === id && listIn(location.href) !== listIn(target) || there && (again === true || snapshot().state === 'failed'));
    want({ id: id ?? '', path: target, owner, request: granted, movedAt: before?.at ?? Date.now(), moves: before?.moves ?? 0, from: !failed && current() === id ? video()?.currentTime ?? 0 : Number(to.searchParams.get('t')?.replace(/s$/, '')) || 0 });
    leaving = failed;
    if (failed || !there && !before) move();
    else if (there && video()?.paused) ask(() => site()?.playVideo(), null);
    report();
    return done;
  },
  /** Plays the video that is open, and no other. `from` starts it at a time. */
  play: ({ id, owner, request, order, until, from }: Asked & { from?: number }) => {
    const player = site();
    if (!isPlayer() || !mine(owner) || !player || !id || current() !== id || ask(() => player.getVideoData()?.video_id, '') !== id) return { done: false };
    const left = patience(request, until);
    if (!due(order)) return { done: false };
    if (!left || broken(request)) return { done: false, rested: true };
    cancelPreview?.();
    allow({ owner, id, request: named(request), until: clock() + left });
    if (typeof from === 'number') player.seekTo(from, true);
    player.playVideo();
    setTimeout(report, 0);
    return done;
  },
  /** Ends the press `request` and every one before it. With `waits` the app only waits for a proof, and asks for the same
   *  press again. It is done once nothing plays. A command that a later one has overtaken stops nothing. */
  pause: args => {
    if (args?.order !== undefined && !due(args.order)) return { done: false };
    revoke(args?.waits === true);
    if (args?.waits !== true) finish(named(args?.request));
    const silent = silence(true);
    setTimeout(report, 0);
    return { done: silent };
  },
  /** The app shows this page itself, and says so again every second while it does. Only then can a finger here start a video. */
  visit: ({ on, owner, order }: { on: boolean; owner?: string; order?: string }) => {
    if (!isPlayer()) {
      // What the person starts here runs without sound for as long as the page is seen.
      clearTimeout(looking);
      if (!on) clicked = null;
      visit = on ? clock() + 3_000 : 0;
      if (on) looking = setTimeout(still, 3_050);
      return { done: still() };
    }
    if (on && mine(owner)) { visitor = owner; visit = clock() + 3_000; return done; }
    if (order !== undefined && !due(order)) return { done: false };
    visit = 0;
    clicked = null;
    revoke();
    return { done: silence(true) };
  },
  /** From its end a video goes on by itself, so that takes a `play` with a time. */
  seek: ({ to, id, owner }: { to: number; id?: string; owner?: string }) => {
    const player = site();
    if (!player || !holds(id) || !mine(owner) || ask(() => player.getPlayerState(), -1) === 0) return { done: false };
    cancelPreview?.();
    player.seekTo(Number(to), true);
    setTimeout(report, 0);
    return done;
  },
  head: withItem(player => player.seekToLiveHead()),
  rate: withItem((player, { to }) => player.setPlaybackRate(Number(to))),
  /** An empty name lets YouTube choose again. */
  quality: withItem((player, { to }) => { seeks++; player.setPlaybackQualityRange(to || 'auto', to || 'auto'); }),
  /** Shows one caption track of [video], in its own words or translated. It is done once the player itself names that track and language. */
  captions: async ({ video: asked, owner, id, into }: { video?: string; owner?: string; id: string; into?: string }) => {
    const player = site(), turn = ++captioned;
    // Only for the same person, video and player, and only the last choice.
    const still = () => turn === captioned && !!player && site() === player && holds(asked) && mine(owner);
    const pause = (ms: number) => new Promise(resolve => setTimeout(resolve, ms));
    if (!still()) return { done: false };
    const track = id ? captions().find(one => one.vssId === id) : undefined;
    const language = into ? languages().find(one => one.languageCode === into) : undefined;
    if (id && !track || into && (!language || track?.isTranslatable !== true)) return { done: false };
    if (id) player.loadModule('captions');
    // The website's caption part needs a moment to load, and has its own list.
    for (let left = 20; ; left--) {
      const found = id && (ask(() => player.getOption('captions', 'tracklist', { includeAsr: true }), []) as Json[]).find(one => one.vss_id === id);
      const translation = language && { translationLanguage: { languageCode: language.languageCode, languageName: text(language.languageName) } };
      if (found || !id) { player.setOption('captions', 'track', found ? { ...found, ...translation } : {}); break; }
      if (!left) return { done: false };
      await pause(250);
      if (!still()) return { done: false };
    }
    for (let left = 10; left; left--) {
      const shown: Json = ask(() => player.getOption('captions', 'track'), {});
      if ((shown.vss_id ?? '') === id && (shown.translationLanguage?.languageCode ?? '') === (into ?? '')) { setTimeout(report, 0); return done; }
      await pause(200);
      if (!still()) return { done: false };
    }
    setTimeout(report, 0);
    return { done: false };
  },
  audioTrack: ({ id, track }: { id: string; track: string }) => {
    const player = site();
    if (!isPlayer() || !player || !id || id !== current() || ask(() => player.getVideoData()?.video_id, '') !== id) return { done: false };
    const matches = audioTracks(player).filter(one => one.languageInfo.id === track);
    if (matches.length !== 1) return { done: false };
    if (!ask(() => { player.setAudioTrack(matches[0]); return true; }, false)) return { done: false };
    setTimeout(report, 250);
    return done;
  },
  captionStyle: (asked: Record<string, string>) => {
    const root = document.documentElement;
    // Any other name leaves that part as YouTube draws it.
    for (const [part, styles] of Object.entries(CAPTION_STYLES)) {
      const style = styles.get(asked[part] ?? '');
      root.toggleAttribute(`data-caption-${part}`, style !== undefined);
      root.style.setProperty(`--caption-${part}`, style ?? '');
    }
    return done;
  },
  /** Turns the sound on again that the person had muted in YouTube's own player. */
  unmute: withItem(() => { theirs = false; loud = null; remember(); }),
  loop: withItem((player, { on }) => player.setLoopVideo(on === true)),
  nextShort: (asked: Asked) => press('Next video', asked ?? {}),
  previousShort: (asked: Asked) => press('Previous video', asked ?? {}),
  /** Leaves the video, so that nothing of it goes on in a page nobody sees. It is done once nothing plays. */
  leave: args => {
    if (args?.order !== undefined && !due(args.order)) return { done: false };
    revoke();
    finish(named(args?.request));
    const silent = silence(true);
    if (current()) go('/feed/library');
    setTimeout(report, 0);
    return { done: silent };
  },
  /** Without `on` the website looks as YouTube made it. `part` is the picture's share of the window's height, `up` lifts the captions,
   *  `zoom` enlarges the picture alone. */
  dress: ({ on, part: share, up, zoom: by }: { on: boolean; part: number; up?: boolean; zoom?: number }) => {
    if (on === false) cancelPreview?.();
    dressed = on !== false;
    raised = up === true;
    zoom = by && by >= 1 && by < 4 ? by : 1;
    if (share > 0 && share <= 1) { part = share; try { sessionStorage.setItem(PART, String(share)); } catch { /* The next document asks again. */ } }
    dress();
    return done;
  },
} satisfies Record<string, Control>;
