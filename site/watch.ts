import type { Control } from '@moksha/page';
import { GUEST, ownerId, signedOut } from './identity.ts';
import type { Answer } from './network.ts';
import { comment, readPage, readShort, readWatch, type Row } from './normalize.ts';
import { current, drawnControl, isPlayer, oneControl, underVideo } from './player.ts';
import { accept, appendCreated, holds, info, reject, replies } from './store.ts';
import { all, endsOf, even, find, markOf, source, text, trim, type Json } from './values.ts';

const wait = (ms: number) => new Promise(done => setTimeout(done, ms));

/** The comments of the open video in the website's own order, to find one of them on its page. */
let threads: { video: string; rows: Row[]; children?: Map<string, string>; form?: string } = { video: '', rows: [] };

/** A reply has its own posting form, but new replies are displayed in the original thread. */
function rememberReply(id: string, parent: string) {
  const children = threads.children ??= new Map<string, string>();
  if (!id || id === parent || children.size >= 2000 && !children.has(id)) return;
  const before = children.get(id);
  // Two parents claiming the same child leave no unambiguous destination.
  children.set(id, before === undefined || before === parent ? parent : '');
}

/** The video an answer is about. The website asks for the next one while its address still names the last. */
const about = (data: Json): string | undefined => data.currentVideoEndpoint?.watchEndpoint?.videoId;

/**
 * The part of the page that belongs to the open video. Shorts keep their neighbours on the page, and a page that moves
 * on still shows the last video for a moment. Null when it is not there.
 */
export function partOf(id: string): Element | null {
  const player = document.querySelector('#movie_player') as Json;
  if (current() !== id || player?.getVideoData?.()?.video_id !== id) return null;
  if (location.pathname !== '/watch') return player.closest('.ytShortsCarouselPlayerSlot') ?? player.closest('shorts-video');
  const parts = underVideo(() => [...document.querySelectorAll('ytm-slim-video-metadata-section-renderer')].filter(drawnControl));
  return parts.length === 1 && source(parts[0])?.videoId === id ? parts[0]! : null;
}

/** The website's own filters over what is next to the open video, and what was told about that video. */
let beside: {
  id: string;
  /** This row of filters and no other, also after the page has loaded again. The app sends it back with a choice. */
  rail: string;
  /** Whose page named them. */
  owner: string | null;
  told: Json;
  filters: Json[];
  /** The names of all of them in the website's order, with those that lead elsewhere. Only a row of buttons with just these is theirs. */
  names: string[];
  /** What the website asks for when a filter is pressed, by name. An answer to anything else is not that filter's. */
  marks: Map<string, string>;
  /** The ends of the lists on the screen, and those of the lists before them. Rows after an earlier end come too late. */
  ends: Set<string>;
  past: Set<string>;
  /** The ends whose next rows have come. */
  used: Set<string>;
  /** Pressed, and not known yet to be the one that is selected. */
  waits: boolean;
  /** What came since the press. It is shown once the website shows the filter as selected. */
  came: { rows: Row[]; more: boolean; ends: string[] }[];
  /** What the press asked for. */
  mark: string;
  /** Pressed without an answer that could be read, so new rows may belong to another filter. */
  lost: boolean;
} | null = null;
const tellBeside = () => { if (beside) info(`watch:${beside.id}`, beside.filters.length ? { ...beside.told, filters: beside.filters, rail: beside.rail } : beside.told); };

/** What each filter asks for. One that says nothing, or a name with two meanings, is left out. */
function marksOf(node: Json): Map<string, string> {
  const marks = new Map<string, string>();
  const twice = new Set<string>();
  for (const one of [...all(node, 'chipCloudChipRenderer'), ...all(node, 'chipViewModel')]) {
    const name = plain(text(one.text)), mark = markOf(one);
    if (!mark) continue;
    if (marks.has(name) && marks.get(name) !== mark) twice.add(name);
    marks.set(name, mark);
  }
  twice.forEach(name => marks.delete(name));
  return marks;
}

/** The first data of a video's page: what it says about the video, and what to watch after it. */
function opened(asked: string, data: Json) {
  const id = about(data) ?? asked;
  const read = readWatch(data, id);
  if (!read) return;
  // One filter is no choice, and one that leads elsewhere is none either.
  const main = data.contents?.singleColumnWatchNextResults;
  const marks = marksOf(main);
  const filters = read.related.chips.filter((one: Json) => !one.links && (one.on || marks.has(plain(one.text))));
  beside = { id, rail: crypto.randomUUID(), owner: ownerId(), told: { id, ...read.about, list: read.list, at: Date.now() }, filters: filters.length > 1 ? filters : [], names: read.related.chips.map((one: Json) => plain(one.text)), marks, ends: new Set(read.related.ends), past: new Set(), used: new Set(), waits: false, came: [], mark: '', lost: false };
  tellBeside();
  accept(`related:${id}`, read.related.rows, read.related.more, false);
}

/** A Short names itself, since the website reads the next ones ahead. */
function shown(data: Json) {
  const read = readShort(data);
  if (!read) return;
  info(`watch:${read.id}`, { ...trim(read), at: Date.now() });
}

/** The threads whose replies were asked for last, with the one on the screen at the end. */
const read: string[] = [];
const READ_MAX = 20;
function rememberThread(key: string) {
  const at = read.indexOf(key);
  if (at >= 0) read.splice(at, 1);
  if (read.push(key) > READ_MAX) read.shift();
}
/** Lists of the open video. Their next rows could not stand without the first ones. */
export const onScreen = (key: string) => key.endsWith(`:${current()}`) || threads.video === current() && read.includes(key);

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

/** A transcript can repeat segments in nested engagement panels. Keep one row per time and text. */
export function transcriptRows(data: Json): Row[] {
  const rows: Row[] = [];
  const seen = new Set<string>();
  for (const part of [...all(data, 'transcriptSegmentRenderer'), ...all(data, 'transcriptSegmentViewModel')]) {
    const start = part?.startMs;
    const words = text(part?.snippet ?? part?.text).trim().slice(0, 1200);
    if (!words || !/^[0-9]{1,10}$/.test(String(start))) continue;
    const key = Number(start) + ' ' + words;
    if (seen.has(key)) continue;
    seen.add(key);
    rows.push({ key: 'segment ' + rows.length, kind: 'segment', data: { seconds: Number(start) / 1000, words } });
    if (rows.length === 2000) break;
  }
  return rows.sort((a, b) => Number(a.data.seconds) - Number(b.data.seconds));
}

/** An answer the page that plays got from YouTube. */
export function watched(answer: Answer) {
  if (!isPlayer() || !answer.body || signedOut(answer.body) !== (ownerId() === GUEST)) return;
  if (answer.kind === 'reel/reel_item_watch' || answer.body.overlay) return shown(answer.body);
  const id = named(answer.path);
  if (!id) return;
  if (answer.kind === 'get_transcript') {
    if (current() !== id || !partOf(id)) return;
    const rows = transcriptRows(answer.body);
    if (rows.length) accept(`transcript:${id}`, rows, false, false);
    else reject(`transcript:${id}`, 'changed');
    return;
  }
  if (answer.kind === 'page') return opened(id, answer.body);
  // A Short's comments come as part of a page, a video's as what is next to it.
  if (answer.kind !== 'next' && answer.kind !== 'browse') return;
  if (answer.body.contents?.singleColumnWatchNextResults) return opened(id, answer.body);
  if (current() !== id) return;
  for (const action of [...answer.body.onResponseReceivedEndpoints ?? [], ...answer.body.onResponseReceivedActions ?? []]) added(id, action, even(answer.mark), answer.sentAt);
}

/** What YouTube calls the list next to a video. */
const BESIDE = ['watch-next-feed', 'related-items'];

/** YouTube names the part of the page that new rows belong to. */
function added(id: string, action: Json, mark: string, sentAt: number) {
  const first = action.reloadContinuationItemsCommand;
  const part = first ?? action.appendContinuationItemsAction;
  if (!part) return;
  const target = String(part.targetId ?? '');
  const given = Array.isArray(part.continuationItems);
  const items: Json[] = given ? part.continuationItems : [];
  const head = items.map(item => item.commentsHeaderRenderer).find(Boolean);
  if (head) info(`comments:${id}`, trim({
    count: text(head.countText) || text(head.commentsCount), mine: find(head.createRenderer, 'authorThumbnail') ? true : undefined,
    needsChannel: !!find(head.createRenderer, 'channelCreationFormEndpoint') || !!find(head.createRenderer, 'prepareAccountEndpoint'),
    sorts: (find(head.sortMenu, 'subMenuItems') ?? []).map((one: Json) => ({ title: text(one.title), on: one.selected === true })),
  }));
  const page = readPage({ onResponseReceivedActions: [{ appendContinuationItemsAction: { continuationItems: items } }] });
  for (const row of page.rows) if (row.kind === "comment") row.data.voteAt = sentAt;
  const parent = /^comment-replies-item-(.+)$/.exec(target)?.[1];
  if (parent) {
    const key = `replies:${id}:${parent}`;
    if (threads.video === id && read.includes(key)) {
      if (threads.rows.some(row => row.key === parent)) {
        for (const row of page.rows) if (row.kind === 'comment') rememberReply(row.key, parent);
      }
      accept(key, page.rows, page.more, holds(key) && !first, endsOf(items));
    }
    return;
  }
  if (/comment/.test(target) || page.rows.some(row => row.kind === 'comment')) {
    const fresh = !!first || threads.video !== id;
    if (head && !page.rows.length && !page.more && !/^0(?: |$)/.test(text(head.countText) || text(head.commentsCount))) return;
    if (fresh) threads = { video: id, rows: [] };
    if (head) threads.form = find(head.createRenderer, 'createCommentEndpoint')?.createCommentParams;
    threads.rows.push(...page.rows.filter(row => row.kind === 'comment'));
    return accept(`comments:${id}`, page.rows, page.more, !fresh, endsOf(items));
  }
  const own = beside?.id === id ? beside : null;
  // An empty batch is the end of this list only when it names the list and answers what the list asks for next. One without any batch, or with rows that can't be read, says nothing about it.
  const over = !page.rows.length && !page.more;
  if (over && (first || !given || items.length || !BESIDE.includes(target) || !own || !mark || own.used.has(mark))) return;
  // Rows of another filter never join the ones on the screen. Only an answer that replaces them all shows a new filter.
  const ends = endsOf(items);
  if (own?.waits) {
    if (first ? mark !== own.mark : !own.came.some(one => one.ends.includes(mark))) return;
    if (first) own.came = [];
    own.used.add(mark);
    own.came.push({ rows: page.rows, more: page.more, ends });
    return;
  }
  if (own?.lost || own?.past.has(mark)) return;
  // The website changed the filter itself. Nothing says which one these rows belong to.
  if (own?.filters.length && first && mark && !own.ends.has(mark)) return;
  if (over && !own?.ends.has(mark)) return;
  ends.forEach(end => own?.ends.add(end));
  if (!first) own?.used.add(mark);
  accept(`related:${id}`, page.rows, page.more, !first, ends);
}

export function voteTarget(video: string, id: string) {
  return commentsFor(video, id) || (threads.video === video && current() === video && !!threads.children?.get(id));
}

export function replyTarget(video: string, id: string, thread: string) {
  if (!thread || !id || !commentsFor(video, thread)) return false;
  if (id === thread) return !threads.children?.has(id);
  return threads.children?.get(id) === thread && !threads.rows.some(row => row.key === id);
}

export function commentsFor(video: string, parent: string, form?: string | null) {
  if (threads.video !== video || current() !== video) return false;
  return parent ? threads.rows.some(row => row.key === parent) : !!form && threads.form === form;
}

/** A creation receipt may contain the new row. Preserve the existing cursor and only append to the original discussion. */
export function posted(target: string, answer: Answer) {
  const [video, parent] = target.split('/');
  if (!video || parent === undefined || current() !== video || threads.video !== video || !partOf(video)) return;
  const created = find(answer.body.actions, parent ? 'createCommentReplyAction' : 'createCommentAction');
  const row = comment(find(created, 'commentRenderer'));
  if (!row || !row.data.by || !row.data.body?.text) return;
  const root = threads.children?.get(parent) ?? parent;
  const key = parent ? `replies:${video}:${root}` : `comments:${video}`;
  if (!parent) {
    if (appendCreated(key, row)) threads.rows.push(row);
    return;
  }
  const original = threads.rows.find(item => item.key === root);
  if (!original || !replyTarget(video, parent, root) || row.key === parent || row.key === root) return;
  // Reply can be pressed before the thread has ever been opened, including its first reply.
  // Start that exact list with the returned row. A later page will deduplicate the same ID.
  rememberThread(key);
  if (!holds(key)) accept(key, [row], Number(original.data.replies) > 0, false);
  else appendCreated(key, row);
  rememberReply(row.key, root);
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
  const identified = all.map(thread => ({
    thread, id: source(thread)?.comment?.commentRenderer?.commentId ?? source(thread.querySelector('ytm-comment-renderer'))?.commentId,
  }));
  const matching = identified.filter(item => item.id === commentId);
  if (matching.length) return matching.length === 1 ? matching[0]!.thread : null;
  if (!by) return null;
  const theirs = identified.filter(item => !item.id && label(item.thread).startsWith(`${by}.`)).map(item => item.thread);
  if (theirs.length < 2) return theirs[0] ?? null;
  const start = plain(body?.text ?? '').slice(0, 24);
  const same = theirs.filter(thread => label(thread).includes(start));
  return same.length === 1 ? same[0]! : null;
}

/** What one of the website's own filters asks for by its own data. Empty when it does not say. */
const asks = (chip: HTMLElement) => markOf(source(chip.closest('ytm-chip-cloud-chip-renderer')));

/** The filters of the open video in the order of its page. Null unless they are the very ones that page named. Another row of buttons with the same word is never meant. */
function rail(id: string): HTMLElement[] | null {
  const around = partOf(id)?.closest('ytm-single-column-watch-next-results-renderer, ytm-watch');
  if (!around || beside?.id !== id) return null;
  const seen = [...around.querySelectorAll<HTMLElement>('chip-shape button, ytm-chip-cloud-chip-renderer .chip-container')].filter(one => !one.closest('[class*=engagement-panel]') && shownAt(one));
  const chips = seen.filter(one => !seen.some(other => other !== one && one.contains(other)));
  if (chips.length !== beside.names.length || !chips.every((one, at) => plain(one.textContent ?? '') === beside!.names[at])) return null;
  // One row holds each of them in a part of its own. Two rows that make up the same names together are not it.
  let row = chips[0]?.parentElement;
  while (row && !chips.every(one => row!.contains(one))) row = row.parentElement;
  if (!row || [...row.children].some(part => chips.filter(one => part.contains(one)).length > 1)) return null;
  // Where the website's own button says what it asks for, that is what this row was told to ask for. The one that is pressed has to say it.
  return chips.every((one, at) => { const mark = asks(one); return !mark || mark === beside!.marks.get(beside!.names[at]!); }) ? chips : null;
}

/** The names the website shows as selected. */
function selected(chips: HTMLElement[]): string[] {
  const marks = chips.map(one => ['aria-selected', 'aria-pressed', 'aria-checked'].map(name => one.getAttribute(name) ?? one.closest('ytm-chip-cloud-chip-renderer')?.getAttribute(name)).find(Boolean));
  const on = marks.some(Boolean) ? marks.map(mark => mark === 'true') : chips.map(one => source(one.closest('ytm-chip-cloud-chip-renderer'))?.isSelected === true);
  return chips.filter((_, at) => on[at]).map(one => plain(one.textContent ?? ''));
}

const buttonsIn = (root: ParentNode | null, label: RegExp) => [...root?.querySelectorAll<HTMLElement>('button') ?? []].filter(button => label.test(`${button.getAttribute('aria-label') ?? ''}`) || label.test((button.textContent ?? '').trim()));

/**
 * Presses until the website asked for more, and says so when it did not. Before every press the page has to be the same
 * person's and still about [video]. A press that finds no single button to mean does nothing.
 */
async function until(key: string, video: string, press: () => boolean, ms = 20_000) {
  const owner = ownerId();
  if (!owner) return reject(key, 'account');
  const before = replies(key);
  const end = Date.now() + ms;
  let ever = false;
  while (Date.now() < end) {
    if (replies(key) > before) return;
    if (ownerId() !== owner) return reject(key, 'account');
    if (current() !== video) break;
    const pressed = press();
    ever ||= pressed;
    for (let turn = 0; turn < (pressed ? 40 : 2) && replies(key) <= before; turn++) await wait(100);
  }
  if (replies(key) <= before) reject(key, ever ? 'failed' : 'changed');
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

// The player mask hides the underlying reading controls, including the comment carousel.
// Only remove our mask during the synchronous lookup. Never leave it off while waiting.
const only = (buttons: HTMLElement[]) => underVideo(() => oneControl(buttons));
const shownAt = (node: Element) => underVideo(() => drawnControl(node));

/** Opens the website's comments, which it loads only then. */
function openComments(id: string): { started: boolean } {
  if (!isPlayer() || id !== current()) return { started: false };
  const key = `comments:${id}`;
  if (holds(key) && threads.video === id) return { started: true };
  return once(key, () => until(key, id, () => {
    // A second press closes the panel that the first one opened.
    if (threads.video !== id && asked === id && document.querySelector('.engagement-panel-comments-section, ytm-comments-header-renderer')) return true;
    const entries = [...document.querySelectorAll<HTMLElement>('yt-video-metadata-carousel-view-model[aria-label^=Comment], comments-entry-point-teaser-view-model, comments-entry-point-header-renderer, ytm-comments-entry-point-header-renderer')];
    // A button in the entry has to name the comments itself, since the entry can also hold others. So does one around the entry, which can be there for something else.
    const around = (button: HTMLElement) => /^(?:(?:view|show|open)\s+)?(?:[\d.,]+\s?[KMB]?\s+)?comments?\b/i.test((button.getAttribute('aria-label') || button.textContent || '').trim()) ? button : [];
    const enclosing = (entry: HTMLElement) => entry.closest<HTMLElement>('button, [role=button]');
    const presses = entries.flatMap(entry => enclosing(entry) ? around(enclosing(entry)!) : (entry.querySelector('button') ? buttonsIn(entry, /\bcomments?\b/i) : entry));
    const open = only([...new Set(entries.length ? presses : buttonsIn(document, /^(View [\d.,KMB]* ?comments?|Show comments)$/i))]);
    if (!partOf(id)) return false;
    open?.click();
    if (open) asked = id;
    return !!open;
  }));
}

/** Some mobile headers expose the orders as chips, others only send a submenu in the response. */
const orderLabel = (button: HTMLElement) => plain(button.textContent || button.getAttribute('aria-label') || '');
function orderButtons(header: Element) {
  return [...header.querySelectorAll<HTMLElement>('button, [role=tab], .chip-container')].filter(button =>
    /^(top( comments)?|newest( first)?|timed)$/i.test(orderLabel(button)) && shownAt(button) &&
    !button.closest(':disabled, [aria-disabled=true], [inert]'));
}

export function commentTools(header: HTMLElement, parent?: Element) {
  const create = source(header)?.createRenderer;
  const reply = source(parent);
  const needsChannel = [create, reply].some(data => !!find(data, 'channelCreationFormEndpoint') || !!find(data, 'prepareAccountEndpoint'));
  const orders = orderButtons(header).map(button => ({
    title: orderLabel(button), on: button.getAttribute('aria-selected') === 'true' || button.getAttribute('aria-pressed') === 'true',
  }));
  const unique = new Set(orders.map(item => item.title.toLowerCase()));
  return { needsChannel, sorts: unique.size === orders.length && orders.filter(item => item.on).length <= 1 ? orders : [] };
}

export const watchControls = {
  /** Read-only. Opening a draft must never click a channel setup button or touch a posting form. */
  commentTools: ({ id, parent }: { id: string; parent?: string }) => {
    if (!isPlayer() || id !== current() || !ownerId() || !partOf(id)) return {};
    const header = only([...document.querySelectorAll<HTMLElement>('ytm-comments-header-renderer, comments-header-view-model')]);
    if (!header) return {};
    const row = parent && voteTarget(id, parent) ? only([...document.querySelectorAll<HTMLElement>('ytm-comment-renderer')]
      .filter(item => source(item)?.commentId === parent)) : null;
    return commentTools(header, row ?? undefined);
  },
  transcript: ({ id }: { id: string }) => {
    const part = partOf(id);
    if (!isPlayer() || !part || location.pathname !== '/watch') return { started: false };
    const key = `transcript:${id}`;
    return once(key, async () => {
      const owner = ownerId();
      if (!owner) return reject(key, 'account');
      const before = replies(key);
      const show = () => only(buttonsIn(document, /^show transcript$/i));
      if (!show()) only(buttonsIn(part, /^(more|show more|description)$/i))?.click();
      for (let turn = 0; turn < 20 && current() === id && ownerId() === owner && !show(); turn++) await wait(100);
      if (owner !== ownerId()) return reject(key, 'account');
      if (id !== current() || !partOf(id)) return;
      const button = show();
      if (!button) return reject(key, 'changed');
      button.click();
      for (let turn = 0; turn < 80 && current() === id && ownerId() === owner && replies(key) === before; turn++) await wait(100);
      if (ownerId() !== owner) return reject(key, 'account');
      if (current() === id && replies(key) === before) reject(key, 'failed');
    });
  },
  sortComments: ({ id, title }: { id: string; title: string }) => {
    if (!isPlayer() || id !== current() || !title || threads.video !== id || !ownerId() || !partOf(id)) return { done: false };
    const headers = [...document.querySelectorAll('ytm-comments-header-renderer, comments-header-view-model')].filter(shownAt);
    if (headers.length !== 1) return { done: false };
    const choices = orderButtons(headers[0]!).filter(button => orderLabel(button) === title);
    if (choices.length !== 1) return { done: false };
    choices[0]!.click();
    return { done: true };
  },
  comments: ({ id }: { id: string }) => openComments(id),
  moreComments: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `comments:${id}`;
    // After the page has loaded again, next rows would stand there without the first ones.
    if (!holds(key)) return openComments(id);
    return once(key, () => until(key, id, () => reach([...document.querySelectorAll('ytm-continuation-item-renderer')].filter(one => !one.closest('ytm-comment-replies-renderer') && one.closest('[class*=engagement-panel]')).at(-1))));
  },
  replies: ({ id, video }: { id: string; video: string }) => {
    if (!isPlayer() || video !== current() || !/^[a-zA-Z0-9._-]{1,256}$/.test(id)) return { started: false };
    const key = `replies:${video}:${id}`;
    rememberThread(key);
    return once(key, () => until(key, video, () => {
      if (threads.video !== video) return openComments(video).started;
      const own = threadOf(id)?.querySelector('ytm-comment-replies-renderer') ?? null;
      const next = [...own?.querySelectorAll<HTMLElement>('ytm-continuation-item-renderer button') ?? []];
      const button = only(next.length ? next : buttonsIn(own, /^[^@]*repl(y|ies)$/i));
      reach(button);
      button?.click();
      return !!button;
    }));
  },
  /** Presses one of the website's own filters over what is next to the video. */
  filterRelated: ({ id, text: title, rail: shown }: { id: string; text: string; rail: string }) => {
    if (!isPlayer() || id !== current() || location.pathname !== '/watch') return { started: false };
    const key = `related:${id}`;
    return once(key, async () => {
      const owner = ownerId();
      if (!owner) return reject(key, 'account');
      const own = beside;
      // The row on the person's screen may be older than this page's, or somebody else's.
      if (!own || !shown || own.rail !== shown || own.owner !== owner) return reject(key, 'changed');
      const name = plain(title);
      const mark = own.marks.get(name);
      // Only what this video's own page named, in that page's own row, and only when one filter can be meant.
      const button = own.id === id && mark && own.filters.filter(one => one.text === title).length === 1 && own.names.filter(one => one === name).length === 1
        ? rail(id)?.[own.names.indexOf(name)] : null;
      if (!mark || !button || asks(button) !== mark) return reject(key, 'changed');
      own.waits = true;
      own.came = [];
      own.mark = mark;
      const still = () => current() === id && ownerId() === owner && beside === own;
      const chosen = () => { const on = selected(rail(id) ?? []); return on.length === 1 && on[0] === name; };
      button.click();
      for (let turn = 0; turn < 120 && !(own.came.length && chosen()) && still(); turn++) await wait(100);
      const sure = own.came.length > 0 && still() && chosen();
      const came = own.came;
      own.waits = false;
      own.came = [];
      own.lost = !sure;
      if (ownerId() !== owner) return reject(key, 'account');
      // Whatever came is not shown under a name that the website does not confirm.
      if (!sure) return reject(key, 'changed');
      own.ends.forEach(end => own.past.add(end));
      own.ends = new Set(came.flatMap(page => page.ends));
      own.ends.forEach(end => own.past.delete(end));
      came.forEach((page, at) => accept(key, page.rows, page.more, at > 0, page.ends));
      own.filters = own.filters.map(one => ({ ...one, on: one.text === title }));
      if (beside === own) tellBeside();
    });
  },
  moreRelated: ({ id }: { id: string }) => {
    if (id !== current()) return { started: false };
    const key = `related:${id}`;
    if (beside?.id === id && beside.lost) { reject(key, 'changed'); return { started: true }; }
    // Without the first of them there is nothing to go on from. They are read again where the page has them, and only there.
    if (beside?.id !== id) {
      const data = (window as Json).ytInitialData;
      if (location.pathname === '/watch' && data?.contents?.singleColumnWatchNextResults && about(data) === id && signedOut(data) === (ownerId() === GUEST)) opened(id, data);
      if (beside?.id !== id) reject(key, 'failed');
      return { started: true };
    }
    return once(key, () => until(key, id, () => reach([...document.querySelectorAll('ytm-continuation-item-renderer')].filter(one => !one.closest('[class*=engagement-panel]')).at(-1))));
  },
} satisfies Record<string, Control>;
