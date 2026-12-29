import type { Control, PageRuntime } from '@moksha/page';
import { go } from './browse.ts';
import { playerResponseNow } from './fresh.ts';
import { account, ownerId } from './identity.ts';
import { timestamp } from './publication.ts';
import { info } from './store.ts';
import { inWindow, isVideo, listIn, only, text, type Json } from './values.ts';

const ROLE = 'moksha-role';
const MOVED = 'moksha-moved';
const TOUCHED = 'moksha-touched';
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
let wanted: { id: string; path: string; until: number; from: number; movedAt: number; moves: number; owner: string; request: string } | null = null;
/** The last thing the app was allowed to start, by the app's own name for it. The app compares it with what it asked for. */
let granted = '';
/** The last move that was made for a request. The tab keeps it, so the same request does not load its page over and over. */
let moved: { request: string; at: number; moves: number } | null = null;

/** What the app names must be who this page belongs to now. A page that belongs to nobody yet matches nobody. */
const mine = (owner: unknown): owner is string => typeof owner === 'string' && owner !== '' && account() === owner;
const named = (request: unknown) => typeof request === 'string' ? request : '';

/** The latest name this document has heard. The app counts up, so an earlier name is a command that was overtaken on its way. */
let latest = '';
/** The parts of a name: which player of the app gave it, and the number it gave. */
const parts = (name: string) => {
  const found = /^(\d{1,20})-(\d{1,9})$/.exec(name);
  return found ? [found[1]!.padStart(20, '0'), found[2]!.padStart(9, '0')].join('-') : '';
};
/** Whether [request] is a real name that no later one has overtaken. From here on it is the latest. */
function due(request: unknown): request is string {
  const next = parts(named(request));
  if (!next || next < parts(latest)) return false;
  latest = request as string;
  return true;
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

/** The video that has played with sound since it was opened, so that a later silence is somebody's choice. */
let heard = '';

/** The request this document was opened for. The one before it still shows its own video for a moment. */
let arrived = '';

/** A video that failed is loaded again. What this document still says about it is old. */
let leaving = false;

/** Nothing may play here until the app asks, or a finger touches the page itself. So it is in every new document, whatever the last one was told. */
let still = true;
let pressed = false;

/** The video that has played since the last word of the app. */
let ran = '';
/** It was paused after that, and not by the app. That can be the person's own choice, so nothing here or in the app starts it again by itself. */
let rested = false;
/** When the sound was last put on. A browser can answer that with a pause, which is nobody's choice. */
let sounded = 0;

/** The move to another Short that waits until the comments are closed. */
let closing: ReturnType<typeof setTimeout> | undefined;

function quiet(on: boolean) {
  still = on;
  if (!on) { ran = ''; rested = false; }
  try { sessionStorage.removeItem(TOUCHED); } catch { /* The next document waits for the app. */ }
  pressed = false;
  clearTimeout(closing);
  closing = undefined;
}

function want(next: typeof wanted) { wanted = next; }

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

function report(soon = true) {
  if (!isPlayer()) return;
  dress();
  hold();
  // A page that is somebody else's, or nobody's yet, starts nothing that was asked for before.
  if (wanted && !mine(wanted.owner)) { want(null); quiet(true); }
  if (wanted && !wanted.id && arrived === wanted.request && isShort() && current()) want({ ...wanted, id: current()!, path: `/shorts/${current()}` });
  persist();
  const now = snapshot();
  now.request = granted;
  if (previewMedia && (previewMedia.media !== video() || previewMedia.id !== now.id || now.ad || now.live))
    cancelPreview?.();
  if (previewMedia && now.state === 'ended') now.previewEnded = true;
  if (still && now.state === 'playing') ask(() => site()?.pauseVideo(), null);
  if (pressed) now.pressed = true;
  if (now.state === 'playing') warm = true;
  // Without a tap in its own page YouTube starts a video without sound. The tap was in the app, however long ago.
  if (now.id && now.id !== heard) {
    if (now.muted) { ask(() => site()?.unMute(), null); sounded = Date.now(); }
    else if (now.state === 'playing' && !now.ad) heard = now.id;
  }
  if (!still && now.id && now.state === 'playing') { ran = now.id; rested = false; }
  else if (!still && now.state === 'paused' && ran === now.id && Date.now() - sounded > 1_500) rested = true;
  if (rested) now.rested = true;
  // An ad that plays is the person's to pause, and so is a video that ran. What was wanted has come.
  if (wanted && now.id === wanted.id && (rested || now.ad && now.state === 'playing')) want(null);
  if (wanted) {
    // The website may pause a video again in its first moment, so it counts as started once it has moved on.
    if (now.id === wanted.id && now.state === 'playing' && !now.ad && (video()?.currentTime ?? 0) > wanted.from + 1 || Date.now() > wanted.until) want(null);
    else if (now.id === wanted.id && (now.state === 'idle' || now.state === 'ready' || now.state === 'paused') && !now.ad && !small()) ask(() => site()?.playVideo(), null);
  }
  const { time, buffered, start, end, ...state } = now;
  const steady = JSON.stringify(state);
  const since = Date.now() - lastAt;
  if (steady === last && (!soon || since < 250) && since < 1000) return;
  if (steady !== last || now.state === 'playing' || soon || since > 5000) {
    last = steady;
    lastAt = Date.now();
    runtime?.feed('playback').set({ ...now, sentAt: lastAt });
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

export function startPlayer(page: PageRuntime) {
  runtime = page;
  if (!isPlayer()) return;
  try {
    part = Number(sessionStorage.getItem(PART)) || 0;
    // Somebody who uses the website itself goes from page to page there.
    still = sessionStorage.getItem(TOUCHED) !== '1';
    moved = JSON.parse(sessionStorage.getItem(MOVED) ?? 'null');
    arrived = named(moved?.request);
  } catch { /* A new page of the player starts without a video. */ }
  for (const event of ['play', 'playing', 'pause', 'waiting', 'seeked', 'ended', 'ratechange', 'volumechange', 'loadedmetadata', 'resize', 'error'])
    document.addEventListener(event, target => { if ((target.target as Element | null)?.nodeName === 'VIDEO') report(); }, true);
  document.addEventListener('pointerdown', event => {
    if (!event.isTrusted || !still) return;
    quiet(false);
    pressed = true;
    try { sessionStorage.setItem(TOUCHED, '1'); } catch { /* The next page waits for a touch as well. */ }
  }, true);
  visualViewport?.addEventListener('scroll', pin);
  visualViewport?.addEventListener('resize', pin);
  setInterval(() => report(false), 250);
  page.onDocument(() => report());
  report();
}

const done = { done: true };
const withPlayer = (work: (player: Json, args: any) => void): Control => args => {
  const player = site();
  if (!player) return { done: false };
  work(player, args ?? {});
  setTimeout(report, 0);
  return done;
};

/** Counts the choices of captions, so that a later one ends the wait of the one before. */
let captioned = 0;

type Asked = { id?: string; owner?: string; request?: string };

/** Moves on from the Short [id], and only from that one. */
const press = (label: string, { id, owner: asker, request }: Asked) => {
  if (!mine(asker) || !isShort() || !id || current() !== id || !due(request)) return { done: false };
  want(null);
  const button = () => only([...document.querySelectorAll<HTMLElement>(`button.ytShortsCarouselShortsA11yNavButton[aria-label="${label}"]`)].filter(inWindow)) as HTMLButtonElement | null;
  // The website names these buttons in its own language. Which is which is not guessed.
  if (!button()) return { done: false, missing: true };
  // At the first and the last Short the button is there but does nothing.
  if (button()!.disabled) return { done: false };
  const owner = ownerId(), player = site();
  // While the comments are open, the website closes them instead of moving on.
  const open = [...document.querySelectorAll<HTMLElement>('ytm-engagement-panel button[aria-label="Close"]')].filter(inWindow);
  const shut = only(open);
  if (!owner) return { done: false };
  if (open.length && !shut) return { done: false, missing: true };
  quiet(false);
  granted = named(request);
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

function preview({ id, start, end, ...asked }: { id: string; start: number; end: number; owner?: string; request?: string }) {
  const player = site(), media = video();
  // The app always says whose page it means and which start this is.
  if (('owner' in asked || 'request' in asked) && !(mine(asked.owner) && due(asked.request))) return { done: false };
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
  want(null);
  quiet(false);
  granted = named(asked.request);
  function stop() {
    if (cancelPreview !== stop) return;
    cancelPreview = undefined;
    previewMedia = undefined;
    media!.removeEventListener('timeupdate', check);
    media!.removeEventListener('ended', stop);
    media!.removeEventListener('emptied', stop);
  }
  function check() {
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
    media.addEventListener('timeupdate', check);
    media.addEventListener('ended', stop);
    media.addEventListener('emptied', stop);
    player.playVideo();
    return done;
  } catch {
    stop();
    return { done: false };
  }
}

export const playerControls = {
  preview, refreshBroadcast,
  /** Opens a video in the page that plays. `path` is an address of YouTube, so a playlist or a time stays with it. `/shorts/` alone opens a Short of YouTube's choice.
   *  With `again` the page is loaded anew, for a video that did not come. The app asks once more under the same `request` when
   *  a new document, or a page that was nobody's for a moment, has proven whose it is. That goes on where the first one led. */
  open: ({ path, again, id: asked, owner, request }: Asked & { path: string; again?: boolean }) => {
    if (!isPlayer() || !mine(owner) || !/^\/(watch\?|shorts\/)/.test(String(path))) return { done: false };
    const before = moved?.request === request ? moved : null;
    let to = new URL(path, location.origin);
    if (to.pathname === '/shorts/' && before && arrived === request && isShort() && current()) to = new URL(`/shorts/${current()}`, location.origin);
    const id = to.pathname === '/watch' ? to.searchParams.get('v') : to.pathname.split('/')[2];
    if (!isVideo(id) && to.pathname !== '/shorts/') return { done: false };
    // The app names the video and its address. A Short of YouTube's choice has no name yet, or by now the one it led to.
    if (asked !== (id ?? '') && !(asked === '' && /^\/shorts\/$/.test(path)) || !due(request)) return { done: false };
    // It ran under this very name and somebody paused it.
    if (rested && granted === request) return { done: false, rested: true };
    const target = to.pathname + to.search;
    cancelPreview?.();
    quiet(false);
    granted = named(request);
    // Opened again, a video starts without sound again.
    if (heard === id) heard = '';
    leaving = false;
    const there = opened(target, id ?? '');
    const failed = !before && (current() === id && listIn(location.href) !== listIn(target) || there && (again === true || snapshot().state === 'failed'));
    want({ id: id ?? '', path: target, owner, request: granted, movedAt: before?.at ?? Date.now(), moves: before?.moves ?? 0, until: Date.now() + 60_000, from: !failed && current() === id ? video()?.currentTime ?? 0 : Number(to.searchParams.get('t')?.replace(/s$/, '')) || 0 });
    leaving = failed;
    if (failed || !there && !before) move();
    // An ad that the app itself stopped meanwhile does not go on by itself.
    else if (there && video()?.paused) ask(() => site()?.playVideo(), null);
    report();
    return done;
  },
  /** Plays the video that is open, and no other. `from` starts it at a time. */
  play: ({ id, owner, request, from }: Asked & { from?: number }) => {
    const player = site();
    if (!isPlayer() || !mine(owner) || !player || !id || current() !== id || ask(() => player.getVideoData()?.video_id, '') !== id || !due(request)) return { done: false };
    if (rested && granted === request) return { done: false, rested: true };
    cancelPreview?.();
    quiet(false);
    granted = named(request);
    if (typeof from === 'number') player.seekTo(from, true);
    player.playVideo();
    setTimeout(report, 0);
    return done;
  },
  /** With a name it counts only while no later start was heard, and no earlier start counts after it. */
  pause: args => { if (named(args?.request) && !due(args.request)) return done; cancelPreview?.(); want(null); quiet(true); return withPlayer(player => player.pauseVideo())(args, document); },
  /** From its end a video goes on by itself, so that takes a `play` with a time. */
  seek: ({ to, id }: { to: number; id?: string }) => {
    const player = site();
    if (!player || !id || current() !== id || ask(() => player.getPlayerState(), -1) === 0) return { done: false };
    cancelPreview?.();
    player.seekTo(Number(to), true);
    setTimeout(report, 0);
    return done;
  },
  head: withPlayer(player => player.seekToLiveHead()),
  rate: withPlayer((player, { to }) => player.setPlaybackRate(Number(to))),
  /** An empty name lets YouTube choose again. */
  quality: withPlayer((player, { to }) => player.setPlaybackQualityRange(to || 'auto', to || 'auto')),
  captions: withPlayer((player, { id, into }) => {
    const video = current(), owner = ownerId();
    const mine = ++captioned;
    const language = into ? languages().find(one => one.languageCode === into) : undefined;
    if (into && !language) return;
    if (id) player.loadModule('captions');
    // The website's caption part needs a moment to load, and has its own list.
    const set = (left: number) => {
      // Only for the same person, video and player, and only the last choice.
      if (mine !== captioned || current() !== video || ownerId() !== owner || site() !== player) return;
      const found = id && (ask(() => player.getOption('captions', 'tracklist', { includeAsr: true }), []) as Json[]).find(one => one.vss_id === id);
      const translation = language && { translationLanguage: { languageCode: language.languageCode, languageName: text(language.languageName) } };
      if (found || !id) player.setOption('captions', 'track', found ? { ...found, ...translation } : {});
      else if (left) setTimeout(set, 250, left - 1);
    };
    set(20);
  }),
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
  mute: withPlayer((player, { on }) => on ? player.mute() : player.unMute()),
  loop: withPlayer((player, { on }) => player.setLoopVideo(on === true)),
  nextShort: (asked: Asked) => press('Next video', asked ?? {}),
  previousShort: (asked: Asked) => press('Previous video', asked ?? {}),
  /** Leaves the video, so that nothing of it goes on in a page nobody sees. */
  leave: args => {
    if (named(args?.request) && !due(args.request)) return done;
    cancelPreview?.();
    want(null);
    quiet(true);
    ask(() => site()?.pauseVideo(), null);
    if (current()) go('/feed/library');
    setTimeout(report, 0);
    return done;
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
