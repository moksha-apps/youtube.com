import type { Control } from '@moksha/page';
import { GUEST, ownerId, signedOut } from './identity.ts';
import type { Answer } from './network.ts';
import { readPage, readShort, readWatch, type Row } from './normalize.ts';
import { current, isPlayer } from './player.ts';
import { accept, holds, info, reject, replies } from './store.ts';
import { find, text, trim, type Json } from './values.ts';

const wait = (ms: number) => new Promise(done => setTimeout(done, ms));

/** The comments of the open video in the website's own order, to find one of them on its page. */
let threads: { video: string; rows: Row[] } = { video: '', rows: [] };

/** The video an answer is about. The website asks for the next one while its address still names the last. */
const about = (data: Json): string | undefined => data.currentVideoEndpoint?.watchEndpoint?.videoId;

/** What each video is called and whose it is, to press a button only where the page shows that very video. */
interface Subject { title: string; channel: string; name: string; handle: string }
const subjects = new Map<string, Subject>();
export const channelOf = (id: string) => subjects.get(id)?.channel ?? '';
export const nameOf = (id: string) => subjects.get(id)?.name ?? '';
function owned(id: string, about: Json) {
  const { channel = '', name = '', handle = '' } = about?.owner ?? {};
  subjects.delete(id);
  subjects.set(id, { title: String(about?.title ?? ''), channel: String(channel), name: String(name), handle: String(handle).toLowerCase() });
  if (subjects.size > 60) subjects.delete(subjects.keys().next().value!);
}

const shownAt = (element: Element) => { const box = element.getBoundingClientRect(); return box.width > 0 && box.height > 0; };
/** The website draws some signs of a title as pictures, so only the rest is compared. */
const bare = (words: string) => words.replace(/[\p{Extended_Pictographic}\u200d\ufe0f\s]+/gu, '');
const words = (root: Element) => [...root.querySelectorAll('*')].filter(one => !one.querySelector('*:not(img)')).map(one => (one.textContent ?? '').trim()).filter(Boolean);
const addressed = (link: Element) => { try { return decodeURIComponent(new URL(link.getAttribute('href')!, location.origin).pathname).replace(/\/shorts$/, '').toLowerCase(); } catch { return ''; } };

/**
 * The part of the page that belongs to the open video. Shorts keep their neighbours on the page, and a page that moves
 * on still shows the last video for a moment. With `owner` it has to name the channel too. Null when that cannot be told.
 */
export function partOf(id: string, owner = false): Element | null {
  const subject = subjects.get(id);
  const player = document.querySelector('#movie_player') as Json;
  if (!subject || current() !== id || player?.getVideoData?.()?.video_id !== id) return null;
  if (location.pathname !== '/watch') {
    const slot: Element | null = player.closest('.ytShortsCarouselPlayerSlot') ?? player.closest('shorts-video');
    if (!slot || !owner) return slot;
    return subject.handle && [...slot.querySelectorAll('yt-reel-channel-bar-view-model a[href]')].some(link => addressed(link) === subject.handle) ? slot : null;
  }
  const parts = [...document.querySelectorAll('ytm-slim-video-metadata-section-renderer')].filter(shownAt);
  const part = parts.length === 1 ? parts[0]! : null;
  if (!part || !subject.title) return null;
  const said = words(part);
  if (!said.some(one => one === subject.title || !!bare(one) && bare(one) === bare(subject.title))) return null;
  if (!owner) return part;
  const handle = said.find(one => /^@\S+$/.test(one));
  if (handle && subject.handle.startsWith('/@')) return `/${handle.toLowerCase()}` === subject.handle ? part : null;
  const label = part.querySelector('yt-channel-bar-header-view-model[aria-label]')?.getAttribute('aria-label') ?? '';
  return subject.name && (label === subject.name || label.startsWith(`${subject.name} `) && /^[\d.,]+/.test(label.slice(subject.name.length + 1))) ? part : null;
}

/** The first data of a video's page: what it says about the video, and what to watch after it. */
function opened(asked: string, data: Json) {
  const id = about(data) ?? asked;
  const read = readWatch(data);
  if (!read) return;
  owned(id, read.about);
  info(`watch:${id}`, { id, ...read.about, list: read.list });
  accept(`related:${id}`, read.related.rows, read.related.more, false);
}

/** A Short names itself, since the website reads the next ones ahead. */
function shown(data: Json) {
  const read = readShort(data);
  if (!read) return;
  owned(read.id, read);
  info(`watch:${read.id}`, trim(read));
}

const named = (path: string) => new URL(path, location.origin).searchParams.get('v') ?? /^\/shorts\/([\w-]{11})/.exec(path)?.[1] ?? null;

let begun = false;
/** The video a document started with. Its data is written in the document, so the website never asks for it. Says whether there is nothing left to wait for. */
export function begin(): boolean {
  if (begun || !isPlayer()) return true;
  const id = current();
  const data = (window as Json).ytInitialData;
  if (data?.overlay && id) { begun = true; if (signedOut(data) === (ownerId() === GUEST)) shown(data); return true; }
  if (!data?.contents) return begun = !id && document.readyState === 'complete';
  begun = true;
  if (id && (about(data) ?? id) === id && signedOut(data) === (ownerId() === GUEST)) opened(id, data);
  return true;
}

/** An answer the page that plays got from YouTube. */
export function watched(answer: Answer) {
  if (!isPlayer() || !answer.body || signedOut(answer.body) !== (ownerId() === GUEST)) return;
  if (answer.kind === 'reel/reel_item_watch' || answer.body.overlay) return shown(answer.body);
  const id = named(answer.path);
  if (!id) return;
  if (answer.kind === 'page') return opened(id, answer.body);
  // A Short's comments come as part of a page, a video's as what is next to it.
  if (answer.kind !== 'next' && answer.kind !== 'browse') return;
  if (answer.body.contents?.singleColumnWatchNextResults) return opened(id, answer.body);
  for (const action of [...answer.body.onResponseReceivedEndpoints ?? [], ...answer.body.onResponseReceivedActions ?? []]) added(id, action);
}

/** YouTube names the part of the page that new rows belong to. */
function added(id: string, action: Json) {
  const first = action.reloadContinuationItemsCommand;
  const part = first ?? action.appendContinuationItemsAction;
  if (!part) return;
  const target = String(part.targetId ?? '');
  const items: Json[] = part.continuationItems ?? [];
  const head = items.map(item => item.commentsHeaderRenderer).find(Boolean);
  if (head) info(`comments:${id}`, trim({
    count: text(head.countText) || text(head.commentsCount), mine: find(head.createRenderer, 'authorThumbnail') ? true : undefined,
    channel: !JSON.stringify(head.createRenderer ?? '').includes('channelCreationFormEndpoint'),
    sorts: (find(head.sortMenu, 'subMenuItems') ?? []).map((one: Json) => ({ title: text(one.title), on: one.selected === true })),
  }));
  const page = readPage({ onResponseReceivedActions: [{ appendContinuationItemsAction: { continuationItems: items } }] });
  const parent = /^comment-replies-item-(.+)$/.exec(target)?.[1];
  if (parent) return accept(`replies:${parent}`, page.rows, page.more, holds(`replies:${parent}`) && !first);
  if (/comment/.test(target) || page.rows.some(row => row.kind === 'comment')) {
    const fresh = !!first || threads.video !== id;
    if (head && !page.rows.length && !page.more) return;
    if (fresh) threads = { video: id, rows: [] };
    threads.rows.push(...page.rows.filter(row => row.kind === 'comment'));
    return accept(`comments:${id}`, page.rows, page.more, !fresh);
  }
  if (page.rows.length || page.more) accept(`related:${id}`, page.rows, page.more, true);
}

const deck = () => [...document.querySelectorAll('ytm-comment-thread-renderer')];

const plain = (words: string) => words.replace(/\s+/g, ' ').trim();

/** The comment's place on the page: the same person, and the same words where that person wrote more than once. */
export function threadOf(commentId: string): Element | null {
  const at = threads.rows.findIndex(row => row.key === commentId);
  if (at < 0) return null;
  const { by, body } = threads.rows[at]!.data as { by?: string; body?: { text?: string } };
  const label = (thread: Element) => plain(thread.querySelector('button[aria-label^="@"], button[class*=CommentRendererContent]')?.getAttribute('aria-label') ?? '');
  const all = deck();
  const theirs = all.filter(thread => label(thread).startsWith(`${by}.`));
  if (theirs.length < 2) return theirs[0] ?? null;
  const start = plain(body?.text ?? '').slice(0, 24);
  const same = theirs.filter(thread => label(thread).includes(start));
  return same.length === 1 ? same[0]! : same.includes(all[at]!) ? all[at]! : null;
}

const buttonIn = (root: ParentNode | null, label: RegExp) => [...root?.querySelectorAll<HTMLElement>('button') ?? []].find(button => label.test(`${button.getAttribute('aria-label') ?? ''}`) || label.test((button.textContent ?? '').trim()));

/** Presses until the website asked for more, and says so when it did not. */
async function until(key: string, press: () => boolean, ms = 20_000) {
  const before = replies(key);
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (replies(key) > before) return;
    const pressed = press();
    for (let turn = 0; turn < (pressed ? 40 : 2) && replies(key) <= before; turn++) await wait(100);
  }
  if (replies(key) <= before) reject(key, 'failed');
}

/**
 * Brings something into the page's own view, in the lists around it as well. `scrollIntoView` would also move what the
 * browser calls visible. That is a small part of the page while the picture is the bar above the tabs, which then stays
 * partly black.
 */
const reach = (element: Element | null | undefined) => {
  for (let around = element?.parentElement; element && around && around !== document.body; around = around.parentElement) {
    if (around.scrollHeight > around.clientHeight && /auto|scroll/.test(getComputedStyle(around).overflowY)) around.scrollTop += element.getBoundingClientRect().bottom - around.getBoundingClientRect().bottom;
  }
  if (element) scrollBy(0, element.getBoundingClientRect().bottom - innerHeight);
  return !!element;
};

let asked = '';
const busy = new Set<string>();
const once = (key: string, work: () => Promise<void>) => {
  if (busy.has(key)) return { started: false };
  busy.add(key);
  void work().catch(() => reject(key, 'failed')).finally(() => busy.delete(key));
  return { started: true };
};

export const watchControls = {
  /** Opens the website's comments, which it loads only then. */
  comments: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `comments:${id}`;
    if (holds(key) && threads.video === id) return { started: true };
    return once(key, () => until(key, () => {
      // A second press closes the panel that the first one opened.
      if (threads.video !== id && asked === id && document.querySelector('.engagement-panel-comments-section, ytm-comments-header-renderer')) return true;
      const entry = document.querySelector<HTMLElement>('yt-video-metadata-carousel-view-model[aria-label^=Comment], comments-entry-point-teaser-view-model, comments-entry-point-header-renderer, ytm-comments-entry-point-header-renderer')
        ?? buttonIn(document, /^(View [\d.,KMB]* ?comments?|Show comments)$/i);
      const open = entry?.closest<HTMLElement>('button, [role=button]') ?? entry?.querySelector<HTMLElement>('button') ?? entry;
      open?.click();
      if (open) asked = id;
      return !!open;
    }));
  },
  moreComments: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `comments:${id}`;
    return once(key, () => until(key, () => reach([...document.querySelectorAll('ytm-continuation-item-renderer')].filter(one => !one.closest('ytm-comment-replies-renderer') && one.closest('[class*=engagement-panel]')).at(-1))));
  },
  replies: ({ id }: { id: string }) => {
    const key = `replies:${id}`;
    return once(key, () => until(key, () => {
      const thread = threadOf(id);
      const button = [...thread?.querySelectorAll<HTMLElement>('ytm-comment-replies-renderer ytm-continuation-item-renderer button') ?? []].at(-1)
        ?? buttonIn(thread?.querySelector('ytm-comment-replies-renderer') ?? null, /^[^@]*repl(y|ies)$/i);
      reach(button);
      button?.click();
      return !!button;
    }));
  },
  moreRelated: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `related:${id}`;
    return once(key, () => until(key, () => reach([...document.querySelectorAll('ytm-continuation-item-renderer')].filter(one => !one.closest('[class*=engagement-panel]')).at(-1))));
  },
} satisfies Record<string, Control>;
